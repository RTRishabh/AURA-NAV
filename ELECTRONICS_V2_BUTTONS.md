# AURA NAV — Electronics V2: Five dedicated buttons
Updated: 17 December 2026. Design specification, **not yet wired or tested**.

## Fixed physical layout
- Three **AURA NAV** buttons on lower-right of cover: A (Previous), B (Next), C (Select).
- Two **AURA NAV** buttons on upper-left of mobile assembly: D (Back), E (Ask AURA).
- Three **original phone controls** (power/lock, volume up, volume down) remain standard phone functions; they are NOT counted as AURA NAV inputs. Existing app interception of volume keys must be disabled or made optional to meet this requirement.
- Raised tactile markers and differentiated shapes must let users identify A–E without sight.

## Retained electronics
- ESP32-S3 N16R8 dev board with headers, USB-C to Android (USB OTG, CDC or tested USB serial interface).
- VL53L5CX 8×8 ToF module (verify chosen breakout's supply voltage and I2C level shifting).
- Seeed Grove Ultrasonic Ranger (single combined SIG connection; ensure its output voltage is safe for 3.3 V ESP32 inputs).
- Five normally-open momentary tactile pushbuttons.
- Common ground, jumper wires, breadboard; no soldering for jury prototype.
- Android phone handles UI, TTS, vibration, GPS, maps, emergency and simulation.

## PROPOSED ESP32-S3 GPIO allocation (validate actual board pin availability)
| Element | ESP32-S3 GPIO | Method |
|---|---|---|
| Button A — Previous | GPIO4 | INPUT_PULLUP, button to GND |
| Button B — Next | GPIO5 | INPUT_PULLUP, button to GND |
| Button C — Select | GPIO6 | INPUT_PULLUP, button to GND |
| Button D — Back | GPIO7 | INPUT_PULLUP, button to GND |
| Button E — Ask AURA | GPIO15 | INPUT_PULLUP, button to GND |
| VL53L5CX SDA | GPIO8 | I2C SDA |
| VL53L5CX SCL | GPIO9 | I2C SCL |
| Grove ultrasonic SIG | GPIO16 | Bidirectional timed pulse; level shift if required |
| Phone connection | USB-C / native USB peripheral | Board USB, not arbitrary GPIO wires |

**Do not** use ESP32-S3 GPIO0/3/45/46 for the five buttons (bootstrapping pins) or GPIO19/20 when the USB peripheral is active. Verify that board headers expose all proposed pins; revisions may differ. Buttons are each individually wired between their GPIO and GND, **not in series**.

## Button interaction model (proposed)
| Input | Short press | Long press |
|---|---|---|
| A Previous | Move focus to previous item | Return to Home |
| B Next | Move focus to next item | Repeat last spoken guidance |
| C Select | Activate focused item | Start/stop detection (confirmation for stop) |
| D Back | Previous screen | Return to Home |
| E Ask AURA | Voice command | Repeat guidance / voice help |

Suggested **two-button shortcuts** (need explicit firmware/app acceptance tests): A+B = Explore, B+C = Navigate, C+D = Transport, D+E = Emergency screen, A+E = repeat status. Do not assign emergency auto-dial to any shortcut. Chords should only trigger after both contacts are stable (e.g. within 120 ms) and must suppress constituent single-button actions. Do not rely on more than 2 simultaneous buttons. Short presses should give optional haptic and spoken feedback. Avoid chording across physically distant positions where uncomfortable.

## Firmware → Android protocol (proposed, newline-delimited JSON over USB serial)
```json
{"type":"button","id":"A","event":"short"}
{"type":"button","id":"E","event":"long"}
{"type":"button","id":"A+B","event":"chord"}
{"type":"distance","left":1200,"center":650,"right":2100}
```
- Distances are millimetres; existing Android code accepts newline JSON keys left, center, right.
- Debounce ~30–50 ms, long press ~700 ms; suppress repeats while held; detect chord as a single event.
- Send button events only on state transitions, not each loop iteration.
- Existing Android app **does not parse button events**; integrate USB button parser, focused-action model, voice acknowledgement and shortcuts before claiming working controls.
- USB permission, connect/disconnect and sensor staleness must be handled. On lost connection, never pretend button/sensor feedback is active.
- Note that single-cable phone power may be insufficient for all peripherals; measure current and validate phone USB-OTG power limits.

## Firmware processing
ESP32-S3 polls five GPIO inputs -> debounce / long press / two-button chord detection -> USB CDC serialized button messages. In parallel, sample ToF over I2C and ultrasonic SIG -> derived obstacle sectors -> USB serialized distance messages. Android receives, dispatches button events to navigation/actions, and announces alerts through TTS / phone haptics.

## Validation checklist
- Test GPIO pull-ups, each distinct contact, and no ghost actions on long hold.
- Test button chord suppression, tactile use with eyes closed, and accessibility feedback.
- Confirm GPIO/voltage compatibility for both sensor breakout boards.
- Confirm USB CDC enumeration and Android USB permission.
- Confirm actual sensor data and button commands together without dropped frames.
- Verify no accidental emergency calls, and UI functionality without physical device.
- Test disconnected and background-app conditions explicitly.

This is a proposed electronics update. It does not claim successful hardware fabrication, firmware flashing, or APK integration.
