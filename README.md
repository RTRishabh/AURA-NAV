# AURA NAV — Android source prototype

Open this folder in Android Studio (Ladybug or newer), using JDK 17 and Android SDK 35. Allow Gradle sync and dependency downloads (Google Maven, Maven Central, JitPack). If Studio asks for a Gradle distribution, select Gradle 8.9. Run on a physical Android 8+ device. Build > Build APK(s) generates a debug APK. No signing secrets are included. This archive does not include a Gradle wrapper binary or APK; use Android Studio or installed Gradle 8.9 (`gradle :app:assembleDebug`).

## Modes
- Hybrid selects a detected supported USB serial device, otherwise the camera. This is selection, not sensor fusion; failed USB connections require manual mode selection.
- Camera uses ML Kit object detection and coarse horizontal image position. It cannot estimate metric distance, detect every hazard, or certify a clear path.
- USB expects newline-delimited UTF-8 JSON at 115200 baud, e.g. `{"left":1200,"center":650,"right":2400}`. All three values must be valid millimetres (1–4000). Firmware must aggregate valid ToF zones and send the data; ultrasonic integration is a firmware responsibility. ESP32-S3 native USB CDC support depends on board and firmware. No firmware or hardware validation is included.
- Simulation produces explicitly fictional readings.
- Detection stops when the activity leaves the foreground. Restart detection after returning from maps or speech recognition. Volume keys work only in the active activity. Launcher is optional through Android's home role settings; restore the original launcher in system settings. Launcher provides curated shortcuts, not a full app drawer.
- Navigation and transit hand off to Google Maps URLs; internet and a compatible browser or maps app may be needed. SOS opens the Indian 112 dialler without placing a call. Location sharing uses a recent cached fix and the Android share sheet, not automatic emergency dispatch.

## Verification checklist
1. Sync and compile with SDK 35 and JDK 17.
2. Test TalkBack, large font sizes, speech engine, volume controls and permission denial.
3. Verify simulation announces its fictional status every time.
4. Test camera with permission granted/denied and varied lighting; do not use for independent mobility.
5. Test USB permission, valid/malformed packets, disconnection and stale data. Verify left/centre/right orientation against real hardware.
6. Test launcher selection and restoration, map handoff, emergency dialler and location sharing.

## Status
Source implementation only. No Android SDK/Gradle or physical phone was available in the authoring environment, so compilation, installation and runtime behaviour are unverified. This is a research prototype, not a certified mobility aid. No face recognition, gesture handwriting, background detection, or simultaneous sensor fusion is implemented. Native Android Views are used instead of Compose to keep the project small.
