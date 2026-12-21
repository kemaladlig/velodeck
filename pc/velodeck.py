"""VeloDeck PC launcher: FastAPI server + native Edge WebView2 window + system tray."""

from __future__ import annotations

import argparse
import ctypes
import os
import socket
import sys
import threading
import time
import traceback
import urllib.request
from pathlib import Path

import uvicorn
from PIL import Image, ImageDraw

from server import adb_bridge, autostart
from server.app import VeloDeckRuntime, create_app
from server.config import DEFAULT_PORT
from server.input_engine import enable_dpi_awareness
from server.paths import bundled_ui_dir, is_frozen, user_data_dir


def create_tray_icon_image() -> Image.Image:
    """Load the generated PC icon PNG for the system tray, falling back to procedural drawing."""
    icon_path = bundled_ui_dir() / "icon.png"
    if icon_path.is_file():
        try:
            with Image.open(icon_path) as raw:
                return raw.convert("RGBA").resize((64, 64), Image.Resampling.LANCZOS)
        except Exception:
            pass
    img = Image.new("RGBA", (64, 64), (11, 13, 18, 255))
    draw = ImageDraw.Draw(img)
    draw.ellipse((6, 6, 58, 58), outline=(56, 189, 248, 255), width=6)
    draw.line((12, 32, 52, 32), fill=(241, 245, 249, 220), width=4)
    draw.line((32, 32, 32, 54), fill=(241, 245, 249, 220), width=4)
    draw.ellipse((24, 24, 40, 40), fill=(26, 32, 48, 255), outline=(56, 189, 248, 255), width=3)
    return img


def wait_for_server(port: int, timeout: float = 8.0) -> None:
    deadline = time.monotonic() + timeout
    url = f"http://127.0.0.1:{port}/api/status"
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(url, timeout=1.0) as resp:
                if resp.status == 200:
                    return
        except Exception:
            time.sleep(0.1)


def _ensure_stdio() -> None:
    """Redirect None stdio streams under pythonw.exe or GUI exe so libraries never fail on .isatty()."""
    if sys.stdout is not None and sys.stderr is not None:
        return
    log_path = (user_data_dir() / "velodeck.log") if is_frozen() else (Path(__file__).resolve().parent / "velodeck.log")
    log_path.parent.mkdir(parents=True, exist_ok=True)
    stream = open(log_path, "a", encoding="utf-8", buffering=1)
    if sys.stdout is None:
        sys.stdout = stream
    if sys.stderr is None:
        sys.stderr = stream


def _set_windows_app_user_model_id() -> None:
    if sys.platform != "win32":
        return

    from ctypes import wintypes

    set_app_id = ctypes.WinDLL("shell32").SetCurrentProcessExplicitAppUserModelID
    set_app_id.argtypes = [wintypes.LPCWSTR]
    set_app_id.restype = ctypes.c_long
    result = set_app_id("VeloDeck.PC")
    if result != 0:
        raise OSError(f"Could not set the VeloDeck taskbar identity (HRESULT 0x{result & 0xFFFFFFFF:08X}).")


def _set_windows_window_icon(icon_path: Path) -> None:
    if sys.platform != "win32" or not icon_path.is_file():
        return

    from ctypes import wintypes

    user32 = ctypes.WinDLL("user32", use_last_error=True)
    enum_windows_proc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
    user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
    user32.EnumWindows.argtypes = [enum_windows_proc, wintypes.LPARAM]
    user32.LoadImageW.argtypes = [
        wintypes.HINSTANCE,
        wintypes.LPCWSTR,
        wintypes.UINT,
        ctypes.c_int,
        ctypes.c_int,
        wintypes.UINT,
    ]
    user32.LoadImageW.restype = wintypes.HANDLE
    user32.SendMessageW.argtypes = [wintypes.HWND, wintypes.UINT, ctypes.c_size_t, ctypes.c_ssize_t]

    app_windows: list[int] = []

    @enum_windows_proc
    def find_main_window(hwnd, _lparam):
        process_id = wintypes.DWORD()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(process_id))
        title = ctypes.create_unicode_buffer(256)
        user32.GetWindowTextW(hwnd, title, len(title))
        if process_id.value == os.getpid() and title.value == "VeloDeck":
            app_windows.append(hwnd)
            return False
        return True

    user32.EnumWindows(find_main_window, 0)
    if not app_windows:
        raise RuntimeError("Could not find the VeloDeck window to apply its taskbar icon.")

    image_icon = 1
    load_from_file = 0x0010
    default_size = 0x0040
    icon_handle = user32.LoadImageW(
        None, str(icon_path), image_icon, 0, 0, load_from_file | default_size
    )
    if not icon_handle:
        raise ctypes.WinError(ctypes.get_last_error())

    wm_seticon = 0x0080
    icon_small = 0
    icon_big = 1
    hwnd = app_windows[0]
    user32.SendMessageW(hwnd, wm_seticon, icon_big, icon_handle)
    user32.SendMessageW(hwnd, wm_seticon, icon_small, icon_handle)


def main() -> int:
    # Dispatch SYSTEM UAC helper modes before redirecting stdio so anonymous pipes stay intact.
    if "--uac-worker" in sys.argv[1:]:
        from server.uac_helper import run_uac_worker

        return run_uac_worker()
    if "--uac-service" in sys.argv[1:]:
        from server.uac_helper import run_uac_service

        return run_uac_service()
    _ensure_stdio()
    try:
        return _run_main()
    except Exception:
        sys.stderr.write(traceback.format_exc())
        sys.stderr.flush()
        raise


def _is_server_running(port: int) -> bool:
    """Return True if VeloDeck server is already listening on localhost:port."""
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/status", timeout=1.0) as resp:
            return resp.status == 200
    except Exception:
        return False


def _focus_existing_instance(port: int) -> bool:
    """If VeloDeck is already running on localhost:port, raise its window and return True."""
    try:
        req = urllib.request.Request(f"http://127.0.0.1:{port}/api/window/show", method="POST", data=b"{}")
        with urllib.request.urlopen(req, timeout=1.0) as resp:
            return resp.status == 200
    except Exception:
        return False


def _run_main() -> int:
    enable_dpi_awareness()
    parser = argparse.ArgumentParser(description="VeloDeck PC")
    parser.add_argument("--headless", action="store_true", help="Run server without desktop window")
    parser.add_argument("--minimized", action="store_true", help="Start hidden in the system tray")
    parser.add_argument("--wait-port", action="store_true", help="Wait briefly for an exiting instance to release the port")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    args = parser.parse_args()

    if args.wait_port:
        deadline = time.monotonic() + 5.0
        while time.monotonic() < deadline and _is_server_running(args.port):
            time.sleep(0.15)

    if args.minimized and _is_server_running(args.port):
        return 0
    if not args.headless and not args.minimized and _focus_existing_instance(args.port):
        return 0

    _app_mutex = None
    if sys.platform == "win32":
        try:
            _app_mutex = ctypes.WinDLL("kernel32", use_last_error=True).CreateMutexW(
                None, False, "Local\\VeloDeckAppMutex"
            )
        except Exception:
            _app_mutex = None

    runtime = VeloDeckRuntime()
    runtime.state.port = args.port
    runtime.state.udp_port = args.port + 1
    app = create_app(runtime)

    config = uvicorn.Config(
        app,
        host="0.0.0.0",
        port=args.port,
        log_level="warning",
        log_config=None,
        ws_ping_interval=None,
    )
    server = uvicorn.Server(config)

    def _run_server() -> None:
        bound_sock = config.bind_socket()
        try:
            bound_sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        except OSError:
            pass
        server.run(sockets=[bound_sock])

    server_thread = threading.Thread(target=_run_server, name="VeloDeckServer", daemon=True)
    server_thread.start()

    wait_for_server(args.port)

    if args.headless:
        print(f"VeloDeck headless listening on http://{runtime.state.lan_ip}:{args.port} (PIN: {runtime.state.pin})")
        try:
            while server_thread.is_alive():
                time.sleep(0.5)
        except KeyboardInterrupt:
            pass
        finally:
            server.should_exit = True
            runtime.shutdown()
        return 0

    import pystray
    import webview

    window_holder: list[webview.Window] = []
    quitting = threading.Event()

    def show_window(_icon=None, _item=None) -> None:
        if window_holder:
            try:
                window_holder[0].show()
                window_holder[0].restore()
            except Exception:
                pass

    runtime.on_show_window = show_window

    def connect_usb(_icon=None, _item=None) -> None:
        adb_bridge.connect_usb_reverse(args.port)

    def toggle_autostart(_icon=None, _item=None) -> None:
        st = autostart.get_autostart_status()
        cur = bool(st.get("enabled", False))
        keep_admin = bool(st.get("run_as_admin", False)) or bool(st.get("runas_compat", False))
        autostart.set_autostart(not cur, minimized=True, run_as_admin=keep_admin if not cur else None)

    def quit_app(icon=None, _item=None) -> None:
        quitting.set()
        if icon is not None:
            try:
                icon.stop()
            except Exception:
                pass
        if window_holder:
            try:
                window_holder[0].destroy()
            except Exception:
                pass
        server.should_exit = True
        runtime.shutdown()

    runtime.on_request_exit = lambda: quit_app(tray)

    window_icon = bundled_ui_dir() / "icon.ico"
    _set_windows_app_user_model_id()

    tray = pystray.Icon(
        "VeloDeck",
        create_tray_icon_image(),
        "VeloDeck",
        menu=pystray.Menu(
            pystray.MenuItem("Show VeloDeck", show_window, default=True),
            pystray.MenuItem("Connect USB (ADB)", connect_usb),
            pystray.MenuItem(
                "Start with Windows",
                toggle_autostart,
                checked=lambda _item: bool(autostart.get_autostart_status().get("enabled", False)),
            ),
            pystray.MenuItem("Quit", quit_app),
        ),
    )

    window = webview.create_window(
        "VeloDeck",
        f"http://127.0.0.1:{args.port}/",
        width=1020,
        height=700,
        min_size=(840, 580),
        hidden=args.minimized,
        background_color="#0B0D12",
    )
    window_holder.append(window)
    if sys.platform == "win32" and window_icon.is_file():
        # pywebview's start(icon=...) only supports GTK and Qt; Windows needs WM_SETICON.
        window.events.shown += lambda: _set_windows_window_icon(window_icon)

    def on_closing() -> bool:
        if quitting.is_set():
            return True
        window.hide()
        return False  # Minimize to system tray unless user explicitly clicks Exit

    window.events.closing += on_closing

    tray_thread = threading.Thread(target=tray.run, name="VeloDeckTray", daemon=True)
    tray_thread.start()

    try:
        webview.start(
            gui="edgechromium",
        )
    finally:
        quit_app(tray)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
