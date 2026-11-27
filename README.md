# Tango32 Installer

Standalone Android APK installer UI, inspired by the system package installer.

- Choose an APK from Android's file picker, or open an APK from a file manager.
- Displays the APK name, icon and package name before confirmation.
- Uses KernelSU/Magisk root to stage the APK under `/data/local/tmp` and call:
  `pm install --bypass-low-target-sdk-block -r`
- Shows the Package Manager output.

## CI builds

GitHub Actions builds a debug APK on pushes, pull requests and manual dispatch. Download the APK from the run's **Artifacts** section. Pushing a version tag (for example `v1.0.0`) also creates a GitHub Release containing the APK.

## Local build

Open the repository in Android Studio or use Gradle 8.9 with JDK 17:

```sh
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`

## Requirements / caveats

- Android 8.0+ (minSdk 26)
- Root via KernelSU/Magisk and approval of the `su` prompt
- Android Package Manager must support `--bypass-low-target-sdk-block`
- Bypass only skips the low target SDK installation block; it does not guarantee old apps will run.
- Experimental utility. Review APKs before installing; root installation may bypass ordinary safeguards.
