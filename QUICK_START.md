# Build without Android Studio
1. Extract this ZIP. Create an empty repository at https://github.com/new (private is fine).
2. In the repository, choose uploading an existing file (or Add file > Upload files). Upload the CONTENTS of the extracted folder, including .github, app, build.gradle and settings.gradle. Commit changes. Do not upload the ZIP itself or a containing folder.
3. Open Actions > Build AURA NAV APK. If no run starts, verify .github/workflows/build-apk.yml exists at the repository root and enable Actions if prompted. Select Run workflow if needed.
4. After a successful run, open it and download AURA_NAV_APK under Artifacts. Extract that ZIP and install AURA_NAV.apk on your Android phone (allow installation from the relevant source when prompted).

The workflow builds a debug-signed APK using Java 17, Gradle 8.9 and Android SDK 35. No signing secrets are needed. Compilation has not been executed here. The app is an experimental prototype, not a validated mobility aid. If the build fails, share the failed step's log.
