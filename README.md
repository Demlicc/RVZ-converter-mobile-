# RVZ Converter

RVZ Converter is a small, mobile-focused Android app for converting Wii disc images. It is inspired by the conversion workflow associated with Dolphin, and provides a compact interface for adding disc images and exporting them.

> This is an independent project. It is not affiliated with or endorsed by the Dolphin Emulator project.

## What it can do

- Add one or more disc image files through Android's document picker
- Scan a selected folder for supported disc images
- Display Wii game metadata, region, file size, and status
- Search and sort the disc library
- Convert selected files or an entire batch
- Convert RVZ and WIA containers to ISO
- Copy existing Wii ISO images to the selected output location
- Choose an output folder with Android's Storage Access Framework
- Verify SHA-1 header integrity and calculate CRC32 output checksums
- Monitor per-file and overall conversion progress
- Cancel an active conversion
- Display conversion logs and show a preview of the conversion workflow

## Supported formats

| Input | Output |
|---|---|
| `.rvz` | `.iso` |
| `.wia` | `.iso` |
| `.iso` (Wii disc image) | `.iso` |

The app detects the source format from its contents. The preview catalog is simulated and does not convert real preview files.

## Requirements

- Android 7.0 (API 24) or newer
- Android Studio with a compatible JDK
- Android SDK 36
- Storage access for source files and an optional output directory

## Build

Clone the project and build it with Gradle:

```bash
./gradlew assembleDebug
```

On Windows:

```bat
gradlew.bat assembleDebug
```

The debug APK is created under:

```text
app/build/outputs/apk/debug/
```

## Usage

1. Open the app.
2. Add files or choose a source folder.
3. Select a disc in the library.
4. Choose **Convert** for one disc or convert the complete batch.
5. Select an output folder.
6. Optionally enable integrity verification.
7. Start the conversion and monitor progress in the dialog.

Conversions are also designed to write to an app-private export directory when no target folder has been selected.

## Legal and responsible use

Only convert disc images that you own or are otherwise authorized to use. This project does not include game files and does not bypass copy protection.

RVZ and related disc-container formats belong to their respective projects and communities. Dolphin name and branding remain the property of the Dolphin Emulator project and are used here only to describe an associated conversion workflow.

## License

This project is licensed under the GNU General Public License, version 3.0 (GPL-3.0-or-later unless otherwise noted). See [`GPL-3.0 license`](GPL-3.0%20license) for the full text.

The source code is distributed under GPL-3.0; copied, modified, or linked components must comply with their own applicable licenses.
