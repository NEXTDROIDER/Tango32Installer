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

## Manual build (Makefile)

You can build the project locally from a PC using the included `makefile-manually`. It provides targets for environment checks, debug/release APK builds, ADB installation, and cleaning build outputs.

### Requirements

- JDK 17
- Gradle 8.9 (if the repository's Gradle Wrapper is not available)
- Android SDK with API 35 installed
- GNU Make

### Clone and build

```sh
git clone https://github.com/NEXTDROIDER/Tango32Installer.git
cd Tango32Installer

# Show available targets
make -f makefile-manually

# Check Java and Gradle
make -f makefile-manually check-env

# Build debug APK
make -f makefile-manually debug
```

The debug APK is generated at:

```
app/build/outputs/apk/debug/app-debug.apk
```

### Available targets

| Command | Description |
|---|---|
| `make -f makefile-manually` | Show help |
| `make -f makefile-manually check-env` | Check Java and Gradle availability |
| `make -f makefile-manually debug` | Build debug APK |
| `make -f makefile-manually release` | Build unsigned release APK |
| `make -f makefile-manually install` | Build debug APK and install it using ADB |
| `make -f makefile-manually clean` | Clean build outputs |

The release target creates an **unsigned** APK. Sign it before distributing it.

