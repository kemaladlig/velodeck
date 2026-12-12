# -*- mode: python ; coding: utf-8 -*-
"""PyInstaller --onedir spec for VeloDeck PC desktop companion."""

from __future__ import annotations

import os
from PyInstaller.utils.hooks import collect_all

spec_dir = SPECPATH
pc_dir = os.path.abspath(os.path.join(spec_dir, ".."))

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
