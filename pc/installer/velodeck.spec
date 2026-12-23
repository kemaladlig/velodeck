# -*- mode: python ; coding: utf-8 -*-
"""PyInstaller --onedir spec for VeloDeck PC desktop companion."""

from __future__ import annotations

import os
import re
from PyInstaller.utils.hooks import collect_all
from PyInstaller.utils.win32.versioninfo import (
    FixedFileInfo,
    StringFileInfo,
    StringStruct,
    StringTable,
    VarFileInfo,
    VarStruct,
    VSVersionInfo,
)

spec_dir = SPECPATH
pc_dir = os.path.abspath(os.path.join(spec_dir, ".."))

with open(os.path.join(pc_dir, "server", "version.py"), "r", encoding="utf-8") as _vf:
    _ver_match = re.search(r'APP_VERSION\s*=\s*"(\d+)\.(\d+)\.(\d+)"', _vf.read())
if not _ver_match:
    raise RuntimeError("Could not parse APP_VERSION from pc/server/version.py")
_ver_tuple = (int(_ver_match.group(1)), int(_ver_match.group(2)), int(_ver_match.group(3)), 0)
_ver_str = f"{_ver_tuple[0]}.{_ver_tuple[1]}.{_ver_tuple[2]}"

version_info = VSVersionInfo(
    ffi=FixedFileInfo(
        filevers=_ver_tuple,
        prodvers=_ver_tuple,
        mask=0x3F,
        flags=0x0,
        OS=0x40004,
        fileType=0x1,
        subtype=0x0,
        date=(0, 0),
    ),
    kids=[
        StringFileInfo(
            [
                StringTable(
                    "040904B0",
                    [
                        StringStruct("CompanyName", "kemaladlig"),
                        StringStruct("FileDescription", "VeloDeck PC Control Center"),
                        StringStruct("FileVersion", f"{_ver_str}.0"),
                        StringStruct("InternalName", "VeloDeck"),
                        StringStruct("OriginalFilename", "VeloDeck.exe"),
                        StringStruct("ProductName", "VeloDeck"),
                        StringStruct("ProductVersion", _ver_str),
                    ],
                )
            ]
        ),
        VarFileInfo([VarStruct("Translation", [1033, 1200])]),
    ],
)

datas = [
    (os.path.join(pc_dir, "ui"), "ui"),
]
binaries = []
hiddenimports = [
    "uvicorn",
    "uvicorn.logging",
    "uvicorn.loops",
    "uvicorn.loops.auto",
    "uvicorn.protocols",
    "uvicorn.protocols.http",
    "uvicorn.protocols.http.auto",
    "uvicorn.protocols.websockets",
    "uvicorn.protocols.websockets.auto",
    "uvicorn.protocols.websockets.websockets_impl",
    "uvicorn.lifespan",
    "uvicorn.lifespan.on",
    "pystray._win32",
    "cv2",
    "dxcam",
    "psutil",
    "mss",
    "PIL",
    "qrcode",
]

for pkg in ("vgamepad", "webview", "pyvirtualcam", "dxcam"):
    try:
        pkg_datas, pkg_bins, pkg_hidden = collect_all(pkg)
        datas.extend(pkg_datas)
        binaries.extend(pkg_bins)
        hiddenimports.extend(pkg_hidden)
    except Exception:
        pass

vigem_msi = os.path.join(
    pc_dir,
    ".venv",
    "Lib",
    "site-packages",
    "vgamepad",
    "win",
    "vigem",
    "install",
    "x64",
    "ViGEmBusSetup_x64.msi",
)
if os.path.isfile(vigem_msi):
    datas.append((vigem_msi, "drivers"))

a = Analysis(
    [os.path.join(pc_dir, "velodeck.py")],
    pathex=[pc_dir],
    binaries=binaries,
    datas=datas,
    hiddenimports=hiddenimports,
    hookspath=[],
    hooksconfig={},
    runtime_hooks=[],
    excludes=["pytest", "_pytest"],
    noarchive=False,
)
pyz = PYZ(a.pure)

exe = EXE(
    pyz,
    a.scripts,
    [],
    exclude_binaries=True,
    name="VeloDeck",
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=False,
    console=False,
    icon=os.path.join(pc_dir, "ui", "icon.ico"),
    version=version_info,
)

coll = COLLECT(
    exe,
    a.binaries,
    a.datas,
    strip=False,
    upx=False,
    upx_exclude=[],
    name="VeloDeck",
)
