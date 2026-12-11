"""Virtual steering wheel & gamepad engine supporting vJoy (DirectInput) and ViGEmBus (Xbox 360)."""

from __future__ import annotations

import json
import os
import threading
import time
from dataclasses import dataclass
from pathlib import Path

from .protocol import GamepadInput, RaceInput, clamp_float
from .vjoy_wheel import VJoyWheel

try:
    import vgamepad as vg
except Exception:  # pragma: no cover - handled cleanly via diagnostics
    vg = None


VALID_RACE_DRIVERS: tuple[str, ...] = ("vjoy", "xinput")

XUSB_BUTTON_BITS: tuple[int, ...] = (
    0x0001,  # DPAD_UP
    0x0002,  # DPAD_DOWN
    0x0004,  # DPAD_LEFT
    0x0008,  # DPAD_RIGHT
    0x0010,  # START
    0x0020,  # BACK
    0x0040,  # LEFT_THUMB
    0x0080,  # RIGHT_THUMB
    0x0100,  # LB
    0x0200,  # RB
    0x1000,  # A
    0x2000,  # B
    0x4000,  # X
    0x8000,  # Y
)


def default_settings_path() -> Path:
    base = Path(os.environ.get("LOCALAPPDATA") or Path.home())
    return base / "VeloDeck" / "settings.json"


def apply_steering_curve(
    raw: float,
    deadzone: float = 0.0,
    linearity: float = 1.0,
    invert: bool = False,
) -> float:
    """Apply deadzone, non-linear response curve, and optional inversion to [-1, 1]."""
    val = clamp_float(raw, -1.0, 1.0)
    if invert:
        val = -val
    dz = clamp_float(deadzone, 0.0, 0.45)
    mag = abs(val)
    if mag <= dz:
        return 0.0
    normalized = (mag - dz) / (1.0 - dz)
    exp = clamp_float(linearity, 0.5, 3.5)
    curved = normalized ** exp
    return curved if val >= 0.0 else -curved


@dataclass
class LiveGamepadState:
    available: bool
    initialized: bool
    error: str = ""
    steer: float = 0.0
    throttle: float = 0.0
    brake: float = 0.0
    lx: float = 0.0
    ly: float = 0.0
    rx: float = 0.0
    ry: float = 0.0
    lt: float = 0.0
    rt: float = 0.0
    buttons: int = 0


class GamepadEngine:
    """Thread-safe virtual wheel (vJoy DirectInput) and Xbox 360 (ViGEmBus) controller manager."""

    def __init__(
        self,
        vjoy_wheel: VJoyWheel | None = None,
        settings_path: Path | None = None,
        default_driver: str | None = None,
    ) -> None:
        self._lock = threading.Lock()
        self._vjoy = vjoy_wheel or VJoyWheel()
        self._settings_path = settings_path or default_settings_path()
        self._pad = None
        self._last_buttons = 0
        self._vigem_available = vg is not None
        self._vigem_error = "" if vg is not None else "vgamepad paketi yuklu degil."
        self._active_backend = "none"
        # When suspended, packets are dropped and both virtual devices stay
        # physically disconnected so games see a clean controller removal.
        self._suspended = False

        vjoy_info = self._vjoy.probe()
        saved_driver = self._load_saved_driver()
        if saved_driver in VALID_RACE_DRIVERS:
            self._race_driver = saved_driver
        elif default_driver in VALID_RACE_DRIVERS:
            self._race_driver = default_driver
        else:
            self._race_driver = "vjoy" if bool(vjoy_info.get("dll_found")) else "xinput"

        self._bind_cancel: threading.Event | None = None
        self._bind_thread: threading.Thread | None = None
        self._bind_state: dict[str, object] = {
            "phase": "idle",
            "axis": "",
            "remaining_sec": 0.0,
            "message": "",
        }

        if self._race_driver == "vjoy":
            self._state = LiveGamepadState(
                available=bool(vjoy_info.get("dll_found")),
                initialized=False,
                error=str(vjoy_info.get("error") or ""),
            )
        else:
            self._state = LiveGamepadState(
                available=self._vigem_available,
                initialized=False,
                error="" if self._vigem_available else self._vigem_error,
            )

        # Plug the Xbox 360 pad in eagerly so games launched BEFORE the first
        # steering packet arrives can already enumerate it (Forza enumerates
        # controllers at startup and often ignores mid-game hot-plug).
        if self._race_driver == "xinput":
            with self._lock:
                if self._ensure_pad_locked():
                    self._active_backend = "xinput"

    def _load_saved_driver(self) -> str | None:
        if not self._settings_path.is_file():
            return None
        try:
            raw = json.loads(self._settings_path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                drv = str(raw.get("race_driver", "")).strip().lower()
                if drv in VALID_RACE_DRIVERS:
                    return drv
        except Exception:
            pass
        return None

    def _save_driver(self, driver: str) -> None:
        data: dict[str, object] = {}
        if self._settings_path.is_file():
            try:
                existing = json.loads(self._settings_path.read_text(encoding="utf-8"))
                if isinstance(existing, dict):
                    data = existing
            except Exception:
                data = {}
        data["race_driver"] = driver
        try:
            self._settings_path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self._settings_path.with_suffix(".json.tmp")
            tmp.write_text(json.dumps(data, indent=2), encoding="utf-8")
            tmp.replace(self._settings_path)
        except Exception:
            pass

    def _cancel_bind_helper_locked(self) -> None:
        if self._bind_cancel is not None:
            self._bind_cancel.set()
            self._bind_cancel = None
        self._bind_state = {
            "phase": "idle",
            "axis": "",
            "remaining_sec": 0.0,
            "message": "",
        }

    def _close_vigem_locked(self) -> None:
        if self._pad is not None:
            try:
                self._pad.reset()
                self._pad.update()
            except Exception:
                pass
            self._pad = None
        self._last_buttons = 0
        if self._active_backend == "xinput":
            self._active_backend = "none"

    def _close_vjoy_locked(self) -> None:
        self._vjoy.close()
        if self._active_backend == "vjoy":
            self._active_backend = "none"

    def _ensure_pad_locked(self) -> bool:
        if self._pad is not None:
            return True
        if vg is None:
            self._vigem_available = False
            self._vigem_error = "vgamepad paketi yuklu degil."
            self._state.available = False
            self._state.initialized = False
            self._state.error = self._vigem_error
            return False
        try:
            self._pad = vg.VX360Gamepad()
            self._vigem_available = True
            self._vigem_error = ""
            self._state.available = True
            self._state.initialized = True
            self._state.error = ""
            return True
        except Exception as exc:
            self._vigem_available = False
            self._vigem_error = f"ViGEmBus baslatilamadi: {exc}"
            self._state.available = False
            self._state.initialized = False
            self._state.error = self._vigem_error
            return False

    def _sync_buttons(self, new_mask: int) -> None:
        changed = self._last_buttons ^ new_mask
        if changed and self._pad is not None:
            for bit in XUSB_BUTTON_BITS:
                if changed & bit:
                    if new_mask & bit:
                        self._pad.press_button(bit)
                    else:
                        self._pad.release_button(bit)
        self._last_buttons = new_mask

    def _reset_state_values_locked(self) -> None:
        self._state.steer = 0.0
        self._state.throttle = 0.0
        self._state.brake = 0.0
        self._state.lx = 0.0
        self._state.ly = 0.0
        self._state.rx = 0.0
        self._state.ry = 0.0
        self._state.lt = 0.0
        self._state.rt = 0.0
        self._state.buttons = 0
        self._last_buttons = 0

    def _apply_race_locked(self, data: RaceInput) -> None:
        self._state.steer = data.steer
        self._state.throttle = data.throttle
        self._state.brake = data.brake
        self._state.lx = data.steer
        self._state.ly = 0.0
        self._state.rx = 0.0
        self._state.ry = 0.0
        self._state.lt = data.brake
        self._state.rt = data.throttle
        self._state.buttons = data.buttons

        if self._race_driver == "vjoy":
            # Critical for Forza: never leave virtual Xbox 360 plugged in alongside vJoy
            self._close_vigem_locked()
            ok = self._vjoy.update(data.steer, data.throttle, data.brake, data.buttons)
            if ok:
                self._active_backend = "vjoy"
                self._state.available = True
                self._state.initialized = True
                self._state.error = ""
            else:
                self._active_backend = "none"
                self._state.initialized = False
                self._state.error = self._vjoy.last_error or "vJoy direksiyon surucusu hazir degil."
            return

        self._close_vjoy_locked()
        if not self._ensure_pad_locked():
            self._active_backend = "none"
            return
        self._active_backend = "xinput"
        self._sync_buttons(data.buttons)
        self._pad.left_joystick_float(x_value_float=data.steer, y_value_float=0.0)
        self._pad.right_joystick_float(x_value_float=0.0, y_value_float=0.0)
        self._pad.left_trigger_float(value_float=data.brake)
        self._pad.right_trigger_float(value_float=data.throttle)
        self._pad.update()

    def set_race_driver(self, driver: str) -> dict[str, object]:
        """Switch Race mode backend between 'vjoy' (DirectInput Wheel) and 'xinput' (Xbox 360)."""
        clean = str(driver).strip().lower()
        if clean not in VALID_RACE_DRIVERS:
            raise ValueError(f"Gecersiz surucu: {driver}")

        with self._lock:
            self._cancel_bind_helper_locked()
            self._reset_state_values_locked()
            self._race_driver = clean
            self._save_driver(clean)
            # Explicit driver switch is an intent to have a pad plugged in.
            self._suspended = False

            if clean == "vjoy":
                self._close_vigem_locked()
                ok = self._vjoy.ensure_acquired()
                if ok:
                    self._active_backend = "vjoy"
                    self._state.available = True
                    self._state.initialized = True
                    self._state.error = ""
                else:
                    self._active_backend = "none"
                    self._state.initialized = False
                    self._state.error = self._vjoy.last_error
            else:
                self._close_vjoy_locked()
                # Plug in immediately on selection so the pad exists before
                # the game enumerates controllers (see __init__ note).
                if self._ensure_pad_locked():
                    self._active_backend = "xinput"
                else:
                    self._active_backend = "none"

        return self.get_live_state()

    def prepare_race_mode(self) -> None:
        """Prepare the selected Race driver when entering Race mode."""
        with self._lock:
            if self._suspended:
                self._close_vigem_locked()
                self._close_vjoy_locked()
                return
            if self._race_driver == "vjoy":
                self._close_vigem_locked()
                if self._vjoy.ensure_acquired():
                    self._active_backend = "vjoy"
                    self._state.available = True
                    self._state.initialized = True
                    self._state.error = ""
                else:
                    self._active_backend = "none"
                    self._state.initialized = False
                    self._state.error = self._vjoy.last_error
            else:
                self._close_vjoy_locked()
                if self._ensure_pad_locked():
                    self._active_backend = "xinput"

    def update_race(self, data: RaceInput) -> None:
        with self._lock:
            if self._suspended:
                return
            self._apply_race_locked(data)

    def update_gamepad(self, data: GamepadInput) -> None:
        with self._lock:
            if self._suspended:
                return
            self._close_vjoy_locked()
            self._state.lx = data.lx
            self._state.ly = data.ly
            self._state.rx = data.rx
            self._state.ry = data.ry
            self._state.lt = data.lt
            self._state.rt = data.rt
            self._state.steer = data.lx
            self._state.throttle = data.rt
            self._state.brake = data.lt
            self._state.buttons = data.buttons

            if not self._ensure_pad_locked():
                self._active_backend = "none"
                return
            self._active_backend = "xinput"
            self._sync_buttons(data.buttons)
            self._pad.left_joystick_float(x_value_float=data.lx, y_value_float=data.ly)
            self._pad.right_joystick_float(x_value_float=data.rx, y_value_float=data.ry)
            self._pad.left_trigger_float(value_float=data.lt)
            self._pad.right_trigger_float(value_float=data.rt)
            self._pad.update()

    def disconnect_virtual(self) -> dict[str, object]:
        """Unplug the virtual controller so Windows/games see a clean removal."""
        with self._lock:
            self._suspended = True
            self._cancel_bind_helper_locked()
            self._reset_state_values_locked()
            self._close_vigem_locked()
            self._close_vjoy_locked()
            self._active_backend = "none"
            self._state.initialized = False
            self._state.error = ""
            if self._race_driver == "vjoy":
                self._state.available = bool(self._vjoy.probe().get("dll_found"))
            else:
                self._state.available = self._vigem_available
        return self.get_live_state()

    def connect_virtual(self) -> dict[str, object]:
        """Re-attach the virtual controller for the active driver."""
        with self._lock:
            self._suspended = False
            self._cancel_bind_helper_locked()
            self._reset_state_values_locked()
            if self._race_driver == "vjoy":
                self._close_vigem_locked()
                if self._vjoy.ensure_acquired():
                    self._active_backend = "vjoy"
                    self._state.initialized = True
                    self._state.available = True
                    self._state.error = ""
                else:
                    self._active_backend = "none"
                    self._state.initialized = False
                    self._state.error = self._vjoy.last_error
            else:
                self._close_vjoy_locked()
                if self._ensure_pad_locked():
                    self._active_backend = "xinput"
                else:
                    self._active_backend = "none"
        return self.get_live_state()

    def reset_neutral(self) -> None:
        with self._lock:
            self._cancel_bind_helper_locked()
            self._reset_state_values_locked()

            if self._pad is not None:
                try:
                    self._pad.reset()
                    self._pad.update()
                except Exception:
                    pass
            # Keep vJoy acquired and centered instead of relinquishing mid-session
            self._vjoy.reset_neutral()

    def close(self) -> None:
        with self._lock:
            self._cancel_bind_helper_locked()
            self._reset_state_values_locked()
            self._close_vigem_locked()
            self._close_vjoy_locked()
            self._state.initialized = False

    def configure_vjoy(self) -> tuple[bool, str]:
        """Run elevated vJoy setup and re-acquire Device #1 if vJoy mode is selected."""
        with self._lock:
            self._cancel_bind_helper_locked()
            self._close_vjoy_locked()

        ok, msg = self._vjoy.configure_elevated()
        with self._lock:
            if ok and self._race_driver == "vjoy" and not self._suspended:
                self._close_vigem_locked()
                if self._vjoy.ensure_acquired():
                    self._active_backend = "vjoy"
                    self._state.available = True
                    self._state.initialized = True
                    self._state.error = ""
                else:
                    self._state.initialized = False
                    self._state.error = self._vjoy.last_error or msg
            elif not ok and self._race_driver == "vjoy":
                self._state.error = msg
        return ok, msg

    def trigger_axis_test(
        self,
        axis: str,
        delay_sec: float = 3.0,
        hold_sec: float = 1.2,
    ) -> tuple[bool, str]:
        """Count down and sweep a single isolated axis for easy Forza key-binding."""
        clean_axis = str(axis).strip().lower()
        if clean_axis not in ("steer", "throttle", "brake"):
            return False, f"Gecersiz eksen: {axis}"

        delay_val = clamp_float(delay_sec, 0.0, 10.0)
        hold_val = clamp_float(hold_sec, 0.2, 3.0)
        axis_labels = {
            "steer": "Direksiyon (X)",
            "throttle": "Gaz (Y)",
            "brake": "Fren (Z)",
        }
        axis_label = axis_labels[clean_axis]

        with self._lock:
            if self._race_driver == "vjoy":
                self._close_vigem_locked()
                if not self._vjoy.ensure_acquired():
                    err = self._vjoy.last_error or "vJoy surucusu hazir degil."
                    self._state.error = err
                    return False, err

            if self._bind_cancel is not None:
                self._bind_cancel.set()
            cancel_ev = threading.Event()
            self._bind_cancel = cancel_ev
            self._bind_state = {
                "phase": "countdown" if delay_val > 0 else "active",
                "axis": clean_axis,
                "remaining_sec": round(delay_val, 1),
                "message": (
                    f"{axis_label} icin {delay_val:.0f} sn icinde Forza atamasina tiklayin..."
                    if delay_val > 0
                    else f"{axis_label} sinyali gonderiliyor..."
                ),
            }

            thread = threading.Thread(
                target=self._run_axis_test,
                args=(clean_axis, axis_label, delay_val, hold_val, cancel_ev),
                name="VeloDeckAxisBind",
                daemon=True,
            )
            self._bind_thread = thread
            thread.start()

        return True, f"{axis_label} atama yardimcisi baslatildi."

    def _run_axis_test(
        self,
        axis: str,
        axis_label: str,
        delay_sec: float,
        hold_sec: float,
        cancel_ev: threading.Event,
    ) -> None:
        try:
            start_wait = time.monotonic()
            while not cancel_ev.is_set():
                elapsed = time.monotonic() - start_wait
                rem = max(0.0, delay_sec - elapsed)
                if rem <= 0.0:
                    break
                with self._lock:
                    if cancel_ev.is_set() or self._bind_cancel is not cancel_ev:
                        return
                    self._bind_state = {
                        "phase": "countdown",
                        "axis": axis,
                        "remaining_sec": round(rem, 1),
                        "message": f"{axis_label} sinyali {rem:.1f} sn sonra gonderilecek...",
                    }
                time.sleep(min(0.1, rem))

            if cancel_ev.is_set():
                return

            with self._lock:
                if cancel_ev.is_set() or self._bind_cancel is not cancel_ev:
                    return
                self._bind_state = {
                    "phase": "active",
                    "axis": axis,
                    "remaining_sec": 0.0,
                    "message": f"{axis_label} test sinyali gonderiliyor...",
                }

            ramp_sec = 0.25
            total_active = ramp_sec + hold_sec
            t0 = time.monotonic()
            while not cancel_ev.is_set():
                dt = time.monotonic() - t0
                if dt >= total_active:
                    break
                val = 0.85 * min(1.0, dt / ramp_sec)
                pkt = RaceInput(
                    steer=val if axis == "steer" else 0.0,
                    throttle=val if axis == "throttle" else 0.0,
                    brake=val if axis == "brake" else 0.0,
                    buttons=0,
                )
                with self._lock:
                    if cancel_ev.is_set() or self._bind_cancel is not cancel_ev:
                        return
                    self._apply_race_locked(pkt)
                time.sleep(0.02)
        finally:
            with self._lock:
                if self._bind_cancel is cancel_ev:
                    self._bind_cancel = None
                    self._bind_state = {
                        "phase": "idle",
                        "axis": "",
                        "remaining_sec": 0.0,
                        "message": "",
                    }
                    self._reset_state_values_locked()
                    self._apply_race_locked(RaceInput(0.0, 0.0, 0.0, 0))

    def is_suspended(self) -> bool:
        return self._suspended

    def get_live_state(self) -> dict[str, object]:
        # Dashboard polls this at 20 Hz; a cached probe keeps the full device
        # inspection (~20 native calls) off the hot path.
        vjoy_info = self._vjoy.probe(max_age_s=2.0)
        with self._lock:
            if self._race_driver == "vjoy":
                available = bool(vjoy_info.get("dll_found"))
                initialized = bool(vjoy_info.get("acquired")) or self._active_backend == "vjoy"
                error = str(vjoy_info.get("error") or self._state.error or "")
                if not vjoy_info.get("error") and initialized:
                    error = ""
            else:
                available = self._vigem_available
                initialized = self._pad is not None
                error = "" if self._vigem_available else self._vigem_error

            self._state.available = available
            self._state.initialized = initialized
            self._state.error = error

            return {
                "available": available,
                "initialized": initialized,
                "error": error,
                "suspended": self._suspended,
                "race_driver": self._race_driver,
                "active_backend": self._active_backend,
                "vjoy": vjoy_info,
                "vigem": {
                    "available": self._vigem_available,
                    "initialized": self._pad is not None,
                    "error": self._vigem_error,
                },
                "bind_helper": dict(self._bind_state),
                "steer": round(self._state.steer, 4),
                "throttle": round(self._state.throttle, 4),
                "brake": round(self._state.brake, 4),
                "lx": round(self._state.lx, 4),
                "ly": round(self._state.ly, 4),
                "rx": round(self._state.rx, 4),
                "ry": round(self._state.ry, 4),
                "lt": round(self._state.lt, 4),
                "rt": round(self._state.rt, 4),
                "buttons": self._state.buttons,
            }
