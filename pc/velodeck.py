"""VeloDeck PC launcher: FastAPI server + native Edge WebView2 window + system tray."""

from __future__ import annotations

import argparse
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


def create_tray_icon_image() -> Image.Image:
    """Load the generated PC icon PNG for the system tray, falling back to procedural drawing."""
    icon_path = Path(__file__).resolve().parent / "ui" / "icon.png"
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
    """Redirect None stdio streams under pythonw.exe so libraries never fail on .isatty()."""
    if sys.stdout is not None and sys.stderr is not None:
        return
    log_path = Path(__file__).resolve().parent / "velodeck.log"
    stream = open(log_path, "a", encoding="utf-8", buffering=1)
    if sys.stdout is None:
        sys.stdout = stream
    if sys.stderr is None:
        sys.stderr = stream


def main() -> int:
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
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    args = parser.parse_args()

    if args.minimized and _is_server_running(args.port):
        return 0
    if not args.headless and not args.minimized and _focus_existing_instance(args.port):
        return 0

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
    server_thread = threading.Thread(target=server.run, name="VeloDeckServer", daemon=True)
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
        cur = bool(autostart.get_autostart_status().get("enabled", False))
        autostart.set_autostart(not cur, minimized=True)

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

    tray = pystray.Icon(
        "VeloDeck",
        create_tray_icon_image(),
        "VeloDeck",
        menu=pystray.Menu(
            pystray.MenuItem("VeloDeck'i Göster", show_window, default=True),
            pystray.MenuItem("USB (ADB) Bağla", connect_usb),
            pystray.MenuItem(
                "Windows ile Başlat",
                toggle_autostart,
                checked=lambda _item: bool(autostart.get_autostart_status().get("enabled", False)),
            ),
            pystray.MenuItem("Çıkış", quit_app),
        ),
    )

    # The window icon is passed to webview.start() below (this pywebview
    # version has no icon= parameter on create_window); without it the
    # WinForms backend falls back to the host pythonw.exe icon in the taskbar.
    window_icon = Path(__file__).resolve().parent / "ui" / "icon.ico"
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
            icon=str(window_icon) if window_icon.is_file() else None,
        )
    finally:
        quit_app(tray)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
