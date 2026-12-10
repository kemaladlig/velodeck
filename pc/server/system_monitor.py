"""On-demand PC hardware snapshot (CPU, RAM, Disk, Network, optional NVIDIA GPU, Top Processes)."""

from __future__ import annotations

import os
import subprocess
import sys
import threading
import time

import psutil

_NET_LOCK = threading.Lock()
_LAST_NET: tuple[float, int, int] | None = None
_CREATE_NO_WINDOW = 0x08000000 if sys.platform == "win32" else 0


def _query_nvidia_gpu() -> dict[str, object] | None:
    try:
        proc = subprocess.run(
            [
                "nvidia-smi",
                "--query-gpu=name,utilization.gpu,temperature.gpu,memory.used,memory.total",
                "--format=csv,noheader,nounits",
            ],
            capture_output=True,
            text=True,
            timeout=1.0,
            check=False,
            creationflags=_CREATE_NO_WINDOW,
        )
        if proc.returncode != 0 or not proc.stdout.strip():
            return None
        line = proc.stdout.strip().splitlines()[0]
        parts = [p.strip() for p in line.split(",")]
        if len(parts) < 5:
            return None
        return {
            "name": parts[0],
            "util_pct": float(parts[1]),
            "temp_c": float(parts[2]),
            "vram_used_mb": float(parts[3]),
            "vram_total_mb": float(parts[4]),
        }
    except Exception:
        return None


def get_system_snapshot() -> dict[str, object]:
    """Collect a single lightweight hardware & process snapshot with zero background polling."""
    global _LAST_NET

    cpu_pct = round(float(psutil.cpu_percent(interval=None)), 1)
    freq = psutil.cpu_freq()
    cpu_mhz = int(round(freq.current)) if freq and freq.current else 0

    vm = psutil.virtual_memory()
    ram_total_gb = round(vm.total / (1024 ** 3), 2)
    ram_used_gb = round((vm.total - vm.available) / (1024 ** 3), 2)

    root_path = os.environ.get("SystemDrive", "C:") + "\\" if sys.platform == "win32" else "/"
    try:
        du = psutil.disk_usage(root_path)
        disk_used_gb = round(du.used / (1024 ** 3), 1)
        disk_total_gb = round(du.total / (1024 ** 3), 1)
        disk_pct = round(float(du.percent), 1)
    except OSError:
        disk_used_gb, disk_total_gb, disk_pct = 0.0, 0.0, 0.0

    net = psutil.net_io_counters()
    now = time.monotonic()
    down_mbps = 0.0
    up_mbps = 0.0
    with _NET_LOCK:
        if _LAST_NET is not None:
            prev_ts, prev_rx, prev_tx = _LAST_NET
            dt = now - prev_ts
            if dt > 0.05:
                down_mbps = round(max(0.0, (net.bytes_recv - prev_rx) * 8.0 / dt / 1_000_000.0), 2)
                up_mbps = round(max(0.0, (net.bytes_sent - prev_tx) * 8.0 / dt / 1_000_000.0), 2)
        _LAST_NET = (now, int(net.bytes_recv), int(net.bytes_sent))

    uptime_sec = max(0, int(time.time() - psutil.boot_time()))

    top_procs: list[dict[str, object]] = []
    try:
        procs = []
        for p in psutil.process_iter(["name", "memory_info"]):
            info = p.info
            name = (info.get("name") or "").strip()
            if not name or name.lower() in ("system idle process", "idle"):
                continue
            mem = info.get("memory_info")
            rss_mb = round((mem.rss / (1024 ** 2)) if mem else 0.0, 1)
            procs.append({"name": name[:36], "ram_mb": rss_mb})
        procs.sort(key=lambda item: float(item["ram_mb"]), reverse=True)
        top_procs = procs[:5]
    except Exception:
        top_procs = []

    gpu = _query_nvidia_gpu()

    return {
        "cpu_pct": cpu_pct,
        "cpu_mhz": cpu_mhz,
        "cpu_cores": psutil.cpu_count(logical=True) or 0,
        "ram_pct": round(float(vm.percent), 1),
        "ram_used_gb": ram_used_gb,
        "ram_total_gb": ram_total_gb,
        "disk_pct": disk_pct,
        "disk_used_gb": disk_used_gb,
        "disk_total_gb": disk_total_gb,
        "down_mbps": down_mbps,
        "up_mbps": up_mbps,
        "uptime_sec": uptime_sec,
        "gpu": gpu,
        "top_processes": top_procs,
    }
