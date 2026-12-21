"""Opt-in Windows startup management via HKCU Run or Task Scheduler (HighestAvailable)."""

from __future__ import annotations

import ctypes
import os
import subprocess
import sys
import tempfile
import time
from ctypes import wintypes
from pathlib import Path
from xml.sax.saxutils import escape as xml_escape

from .input_engine import is_process_elevated
from .paths import is_frozen

try:
    import winreg
except ImportError:  # pragma: no cover
    winreg = None  # type: ignore[assignment]

IS_WINDOWS = sys.platform == "win32" and winreg is not None
RUN_KEY_PATH = r"Software\Microsoft\Windows\CurrentVersion\Run"
APPCOMPAT_LAYERS_PATH = r"Software\Microsoft\Windows NT\CurrentVersion\AppCompatFlags\Layers"
VALUE_NAME = "VeloDeck"
TASK_NAME = "VeloDeck"

_CREATE_NO_WINDOW = 0x08000000
_SEE_MASK_NOCLOSEPROCESS = 0x00000040
_WAIT_TIMEOUT_MS = 30_000

# build_status() runs at 20 Hz from the dashboard socket; cache briefly and
# invalidate whenever set_autostart() changes the registration.
_STATUS_CACHE_TTL_S = 5.0
_status_cache: dict[str, object] | None = None
_status_cache_ts: float = 0.0


def _invalidate_status_cache() -> None:
    global _status_cache, _status_cache_ts
    _status_cache = None
    _status_cache_ts = 0.0


def _resolve_launcher_parts(minimized: bool = True, pc_dir: Path | None = None) -> tuple[Path, str, Path]:
    """Return (executable, arguments, working_dir) for VeloDeck startup."""
    flag = "--minimized" if minimized else ""
    if pc_dir is None and is_frozen():
        exe = Path(sys.executable).resolve()
        return exe, flag, exe.parent
    base_dir = (pc_dir or Path(__file__).resolve().parents[1]).resolve()
    venv_pyw = base_dir / ".venv" / "Scripts" / "pythonw.exe"
    venv_py = base_dir / ".venv" / "Scripts" / "python.exe"
    if venv_pyw.is_file():
        py_exe = venv_pyw
    elif venv_py.is_file():
        py_exe = venv_py
    else:
        py_exe = Path(sys.executable).resolve()
    script_path = base_dir / "velodeck.py"
    args = f'"{script_path}" {flag}'.strip()
    return py_exe, args, base_dir


def build_autostart_command(minimized: bool = True, pc_dir: Path | None = None) -> str:
    """Build the quoted HKCU Run command preferring frozen VeloDeck.exe or .venv pythonw.exe."""
    exe, args, _ = _resolve_launcher_parts(minimized=minimized, pc_dir=pc_dir)
    return f'"{exe}" {args}'.strip()


def build_task_xml(
    exe_path: str,
    arguments: str,
    working_dir: str,
    run_elevated: bool = True,
    user_id: str | None = None,
) -> str:
    """Build a Windows Task Scheduler 1.2 XML definition suitable for laptop battery operation."""
    run_level = "HighestAvailable" if run_elevated else "LeastPrivilege"
    user_node = f"\n      <UserId>{xml_escape(user_id)}</UserId>" if user_id else ""
    args_node = f"\n      <Arguments>{xml_escape(arguments)}</Arguments>" if arguments else ""
    work_node = f"\n      <WorkingDirectory>{xml_escape(working_dir)}</WorkingDirectory>" if working_dir else ""
    return (
        '<?xml version="1.0" encoding="UTF-16"?>\n'
        '<Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">\n'
        "  <RegistrationInfo>\n"
        "    <Description>Start VeloDeck at Windows sign-in.</Description>\n"
        "  </RegistrationInfo>\n"
        "  <Triggers>\n"
        "    <LogonTrigger>\n"
        "      <Enabled>true</Enabled>"
        f"{user_node}\n"
        "    </LogonTrigger>\n"
        "  </Triggers>\n"
        "  <Principals>\n"
        '    <Principal id="Author">'
        f"{user_node}\n"
        "      <LogonType>InteractiveToken</LogonType>\n"
        f"      <RunLevel>{run_level}</RunLevel>\n"
        "    </Principal>\n"
        "  </Principals>\n"
        "  <Settings>\n"
        "    <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>\n"
        "    <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>\n"
        "    <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>\n"
        "    <AllowHardTerminate>true</AllowHardTerminate>\n"
        "    <StartWhenAvailable>true</StartWhenAvailable>\n"
        "    <RunOnlyIfNetworkAvailable>false</RunOnlyIfNetworkAvailable>\n"
        "    <IdleSettings>\n"
        "      <StopOnIdleEnd>false</StopOnIdleEnd>\n"
        "      <RestartOnIdle>false</RestartOnIdle>\n"
        "    </IdleSettings>\n"
        "    <AllowStartOnDemand>true</AllowStartOnDemand>\n"
        "    <Enabled>true</Enabled>\n"
        "    <Hidden>false</Hidden>\n"
        "    <RunOnlyIfIdle>false</RunOnlyIfIdle>\n"
        "    <WakeToRun>false</WakeToRun>\n"
        "    <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>\n"
        "    <Priority>7</Priority>\n"
        "  </Settings>\n"
        '  <Actions Context="Author">\n'
        "    <Exec>\n"
        f"      <Command>{xml_escape(exe_path)}</Command>"
        f"{args_node}"
        f"{work_node}\n"
        "    </Exec>\n"
        "  </Actions>\n"
        "</Task>\n"
    )


def _current_windows_user_id() -> str | None:
    domain = os.environ.get("USERDOMAIN", "").strip()
    user = os.environ.get("USERNAME", "").strip()
    if not user:
        return None
    return f"{domain}\\{user}" if domain else user


def _run_hidden(cmd: list[str], timeout: float = 8.0) -> subprocess.CompletedProcess[str]:
    kwargs: dict[str, object] = {
        "capture_output": True,
        "text": True,
        "errors": "replace",
        "timeout": timeout,
        "check": False,
    }
    if sys.platform == "win32":
        kwargs["creationflags"] = _CREATE_NO_WINDOW
    return subprocess.run(cmd, **kwargs)  # type: ignore[arg-type]


def _run_elevated_and_wait(exe: str, params: str) -> tuple[bool, int]:
    """Run a helper binary elevated via ShellExecuteExW and wait for its exit code."""
    if sys.platform != "win32":
        return False, -1

    class _SHELLEXECUTEINFOW(ctypes.Structure):
        _fields_ = [
            ("cbSize", wintypes.DWORD),
            ("fMask", wintypes.ULONG),
            ("hwnd", wintypes.HWND),
            ("lpVerb", wintypes.LPCWSTR),
            ("lpFile", wintypes.LPCWSTR),
            ("lpParameters", wintypes.LPCWSTR),
            ("lpDirectory", wintypes.LPCWSTR),
            ("nShow", ctypes.c_int),
            ("hInstApp", wintypes.HINSTANCE),
            ("lpIDList", ctypes.c_void_p),
            ("lpClass", wintypes.LPCWSTR),
            ("hkeyClass", wintypes.HKEY),
            ("dwHotKey", wintypes.DWORD),
            ("hIconOrMonitor", wintypes.HANDLE),
            ("hProcess", wintypes.HANDLE),
        ]

    shell32 = ctypes.WinDLL("shell32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    shell32.ShellExecuteExW.argtypes = (ctypes.POINTER(_SHELLEXECUTEINFOW),)
    shell32.ShellExecuteExW.restype = wintypes.BOOL
    kernel32.WaitForSingleObject.argtypes = (wintypes.HANDLE, wintypes.DWORD)
    kernel32.WaitForSingleObject.restype = wintypes.DWORD
    kernel32.GetExitCodeProcess.argtypes = (wintypes.HANDLE, ctypes.POINTER(wintypes.DWORD))
    kernel32.GetExitCodeProcess.restype = wintypes.BOOL
    kernel32.CloseHandle.argtypes = (wintypes.HANDLE,)
    kernel32.CloseHandle.restype = wintypes.BOOL

    sei = _SHELLEXECUTEINFOW()
    sei.cbSize = ctypes.sizeof(_SHELLEXECUTEINFOW)
    sei.fMask = _SEE_MASK_NOCLOSEPROCESS
    sei.lpVerb = "runas"
    sei.lpFile = exe
    sei.lpParameters = params
    sei.nShow = 0  # SW_HIDE
    if not shell32.ShellExecuteExW(ctypes.byref(sei)):
        return False, -1
    if not sei.hProcess:
        return True, 0
    try:
        wait_res = kernel32.WaitForSingleObject(sei.hProcess, _WAIT_TIMEOUT_MS)
        if wait_res != 0:
            return False, -2
        exit_code = wintypes.DWORD(1)
        if not kernel32.GetExitCodeProcess(sei.hProcess, ctypes.byref(exit_code)):
            return False, -3
        return True, int(exit_code.value)
    finally:
        kernel32.CloseHandle(sei.hProcess)


def is_runasadmin_compat_set(target_exe: Path | None = None) -> bool:
    """True when HKCU/HKLM AppCompatFlags Layers forces RUNASADMIN on VeloDeck's executable."""
    if not IS_WINDOWS:
        return False
    exe = target_exe or _resolve_launcher_parts()[0]
    candidates = {str(exe), str(exe.resolve())}
    for hive in (winreg.HKEY_CURRENT_USER, winreg.HKEY_LOCAL_MACHINE):
        try:
            with winreg.OpenKey(hive, APPCOMPAT_LAYERS_PATH, 0, winreg.KEY_READ) as key:
                for cand in candidates:
                    try:
                        val, _ = winreg.QueryValueEx(key, cand)
                        tokens = str(val or "").upper().split()
                        if "RUNASADMIN" in tokens:
                            return True
                    except FileNotFoundError:
                        continue
        except OSError:
            continue
    return False


def _query_registry_command() -> str:
    if not IS_WINDOWS:
        return ""
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY_PATH, 0, winreg.KEY_READ) as key:
            value, _ = winreg.QueryValueEx(key, VALUE_NAME)
            return str(value or "").strip()
    except OSError:
        return ""


def _query_scheduled_task() -> tuple[bool, bool, str]:
    """Return (exists, run_as_admin, command_summary) for the VeloDeck logon task."""
    if not IS_WINDOWS:
        return False, False, ""
    try:
        proc = _run_hidden(["schtasks", "/Query", "/TN", TASK_NAME, "/XML"])
        if proc.returncode != 0 or not proc.stdout:
            return False, False, ""
        xml_text = proc.stdout
        run_admin = "HighestAvailable" in xml_text
        cmd = ""
        args = ""
        if "<Command>" in xml_text and "</Command>" in xml_text:
            cmd = xml_text.split("<Command>", 1)[1].split("</Command>", 1)[0].strip()
        if "<Arguments>" in xml_text and "</Arguments>" in xml_text:
            args = xml_text.split("<Arguments>", 1)[1].split("</Arguments>", 1)[0].strip()
        summary = f'"{cmd}" {args}'.strip() if cmd else TASK_NAME
        return True, run_admin, summary
    except Exception:
        return False, False, ""


def _install_scheduled_task(minimized: bool = True, pc_dir: Path | None = None) -> tuple[bool, str, str]:
    exe, args, work_dir = _resolve_launcher_parts(minimized=minimized, pc_dir=pc_dir)
    xml_body = build_task_xml(
        exe_path=str(exe),
        arguments=args,
        working_dir=str(work_dir),
        run_elevated=True,
        user_id=_current_windows_user_id(),
    )
    cmd_summary = f'"{exe}" {args}'.strip()
    tmp_path: Path | None = None
    try:
        fd, raw_path = tempfile.mkstemp(prefix="velodeck_task_", suffix=".xml")
        os.close(fd)
        tmp_path = Path(raw_path)
        tmp_path.write_text(xml_body, encoding="utf-16")
        if is_process_elevated():
            proc = _run_hidden(["schtasks", "/Create", "/TN", TASK_NAME, "/XML", str(tmp_path), "/F"], timeout=12.0)
            if proc.returncode == 0:
                return True, cmd_summary, "VeloDeck will start as Administrator in the system tray at Windows login."
            detail = (proc.stderr or proc.stdout or "").strip() or f"exit {proc.returncode}"
            return False, "", f"Could not create startup task: {detail}"
        launched, exit_code = _run_elevated_and_wait(
            "schtasks.exe",
            f'/Create /TN "{TASK_NAME}" /XML "{tmp_path}" /F',
        )
        if not launched:
            return False, "", "Administrator approval was cancelled or denied."
        if exit_code != 0:
            return False, "", f"Could not create startup task (exit {exit_code})."
        return True, cmd_summary, "VeloDeck will start as Administrator in the system tray at Windows login."
    except Exception as exc:
        return False, "", f"Could not create startup task: {exc}"
    finally:
        if tmp_path is not None:
            tmp_path.unlink(missing_ok=True)


def _remove_scheduled_task() -> tuple[bool, str]:
    exists, _, _ = _query_scheduled_task()
    if not exists:
        return True, ""
    try:
        proc = _run_hidden(["schtasks", "/Delete", "/TN", TASK_NAME, "/F"], timeout=10.0)
        if proc.returncode == 0:
            return True, ""
        launched, exit_code = _run_elevated_and_wait(
            "schtasks.exe",
            f'/Delete /TN "{TASK_NAME}" /F',
        )
        if not launched:
            return False, "Administrator approval is required to remove the startup task."
        if exit_code != 0:
            return False, f"Could not remove the startup task (exit {exit_code})."
        return True, ""
    except Exception as exc:
        return False, f"Could not remove the startup task: {exc}"


def _remove_registry_value() -> None:
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY_PATH, 0, winreg.KEY_SET_VALUE) as key:
            try:
                winreg.DeleteValue(key, VALUE_NAME)
            except FileNotFoundError:
                pass
    except FileNotFoundError:
        pass


def get_autostart_status() -> dict[str, object]:
    """Read current Windows startup status (HKCU Run or Task Scheduler)."""
    global _status_cache, _status_cache_ts
    if _status_cache is not None and (time.monotonic() - _status_cache_ts) < _STATUS_CACHE_TTL_S:
        return dict(_status_cache)
    if not IS_WINDOWS:
        result: dict[str, object] = {
            "supported": False,
            "enabled": False,
            "command": "",
            "method": "none",
            "run_as_admin": False,
            "runas_compat": False,
            "warning": "",
        }
    else:
        runas_compat = is_runasadmin_compat_set()
        try:
            task_exists, task_admin, task_cmd = _query_scheduled_task()
            reg_cmd = _query_registry_command()
            if task_exists:
                result = {
                    "supported": True,
                    "enabled": True,
                    "command": task_cmd,
                    "method": "task",
                    "run_as_admin": task_admin,
                    "runas_compat": runas_compat,
                    "warning": "",
                }
            elif reg_cmd:
                warn = (
                    "Run as Administrator compatibility is enabled on VeloDeck.exe; "
                    "switch to Admin startup (Task Scheduler) so Windows runs it at sign-in."
                    if runas_compat
                    else ""
                )
                result = {
                    "supported": True,
                    "enabled": True,
                    "command": reg_cmd,
                    "method": "registry",
                    "run_as_admin": False,
                    "runas_compat": runas_compat,
                    "warning": warn,
                }
            else:
                result = {
                    "supported": True,
                    "enabled": False,
                    "command": "",
                    "method": "none",
                    "run_as_admin": False,
                    "runas_compat": runas_compat,
                    "warning": "",
                }
        except OSError:
            result = {
                "supported": False,
                "enabled": False,
                "command": "",
                "method": "none",
                "run_as_admin": False,
                "runas_compat": runas_compat,
                "warning": "",
            }
    _status_cache = dict(result)
    _status_cache_ts = time.monotonic()
    return result


def set_autostart(
    enabled: bool,
    minimized: bool = True,
    pc_dir: Path | None = None,
    run_as_admin: bool | None = None,
) -> dict[str, object]:
    """Enable/disable Windows auto-start using HKCU Run or an elevated Logon Scheduled Task."""
    _invalidate_status_cache()
    if not IS_WINDOWS:
        return {
            "ok": False,
            "supported": False,
            "enabled": False,
            "command": "",
            "method": "none",
            "run_as_admin": False,
            "runas_compat": False,
            "message": "Auto-start is only supported on Windows.",
        }

    try:
        runas_compat = is_runasadmin_compat_set()
        if enabled:
            use_task = bool(run_as_admin) if run_as_admin is not None else runas_compat
            if use_task:
                ok, cmd_summary, msg = _install_scheduled_task(minimized=minimized, pc_dir=pc_dir)
                if not ok:
                    cur = get_autostart_status()
                    return {"ok": False, **cur, "message": msg}
                _remove_registry_value()
                _invalidate_status_cache()
                return {
                    "ok": True,
                    "supported": True,
                    "enabled": True,
                    "command": cmd_summary,
                    "method": "task",
                    "run_as_admin": True,
                    "runas_compat": runas_compat,
                    "warning": "",
                    "message": msg,
                }

            ok_rm, rm_err = _remove_scheduled_task()
            if not ok_rm:
                cur = get_autostart_status()
                return {"ok": False, **cur, "message": rm_err}
            cmd = build_autostart_command(minimized=minimized, pc_dir=pc_dir)
            with winreg.CreateKeyEx(winreg.HKEY_CURRENT_USER, RUN_KEY_PATH, 0, winreg.KEY_SET_VALUE) as key:
                winreg.SetValueEx(key, VALUE_NAME, 0, winreg.REG_SZ, cmd)
            _invalidate_status_cache()
            warn = (
                "Run as Administrator compatibility is enabled; Windows blocks HKCU Run for elevated apps. "
                "Enable 'Start as Administrator' to use Task Scheduler."
                if runas_compat
                else ""
            )
            return {
                "ok": True,
                "supported": True,
                "enabled": True,
                "command": cmd,
                "method": "registry",
                "run_as_admin": False,
                "runas_compat": runas_compat,
                "warning": warn,
                "message": warn or "VeloDeck will start in the system tray at Windows login.",
            }

        _remove_registry_value()
        ok_rm, rm_err = _remove_scheduled_task()
        _invalidate_status_cache()
        if not ok_rm:
            cur = get_autostart_status()
            return {"ok": False, **cur, "message": rm_err}
        return {
            "ok": True,
            "supported": True,
            "enabled": False,
            "command": "",
            "method": "none",
            "run_as_admin": False,
            "runas_compat": runas_compat,
            "warning": "",
            "message": "Auto-start at Windows login disabled.",
        }
    except OSError as exc:
        cur = get_autostart_status()
        return {
            "ok": False,
            **cur,
            "message": f"Could not update the startup setting: {exc}",
        }
