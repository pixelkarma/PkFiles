# PkFiles

PkFiles is a Kotlin and Jetpack Compose Material 3 file manager for the PkLauncher app family. Install the APK on Android 11 or later to find **PkFiles** in PkLauncher’s app list. Its package is `com.pixelkarma.pkfiles`.

## Browse and manage files

- Landscape shows both folders side by side. In portrait, tap a folder tab to switch panes. Copy and Move target the folder displayed in the other pane.
- Tap a row or its icon to toggle its checkbox. Use the arrow at the right to open a folder. A lock marks entries the app cannot read or traverse. Long-press a row to open its context menu, which includes file operations and clipboard actions. Copying several names or paths puts one on each line.
- The Home button lists standard storage locations. The scrollable shortcut bar contains the entries from **Settings → Shortcuts**. Add a shortcut with the plus button, browse for its path, drag its handle to rearrange it, or swipe left to delete it. The view menu can also add the current folder to Shortcuts after you confirm its title. Each pane shows the total size of its direct files in the lower right.
- Hidden files are shown by default. Change this under **Settings → Show hidden files**. Use the view menu to select all visible files or invert selection. **Settings → Large font** adds 3 sp to PkFiles text sizes. **Settings → Interface tint** offers six saved color presets.
- Batch rename supports literal or regular-expression replacement, case matching, prefixes, suffixes, numbering and extension preservation. The dialog previews the resulting names before applying the changes in the pane’s sort order.
- When available, **Preview** shows a pop-up with images, UTF-8 text, the first page of a PDF, ZIP contents or a video thumbnail. **Open with** delegates the file to Android’s chooser. PkFiles shares a read-only URI for each explicitly opened or shared file.
- Compress folders or files as ZIP, or one file as GZIP. ZIP extraction creates a new folder and GZIP extraction creates a new file. Split creates a `.parts` folder. Select that folder and choose **Join parts** to reassemble its numbered chunks and verify the original SHA-256 checksum.
- File operations run off the UI thread. Destination conflicts surface as errors. Cancel stops at the next supported interruption point and preserves completed items. Delete requires confirmation and removes selected files directly.

**Enable all-files access** opens Android’s All files access settings. The grant enables direct browsing and modification of supported shared storage. Device root shows paths readable by the app’s Android identity. Android still protects other apps’ private data paths and privileged system locations. App files is available before granting access. See [Android’s all-files access documentation](https://developer.android.com/training/data-storage/manage-all-files).

| Keys | Action |
| --- | --- |
| Tab | Switch active pane |
| Ctrl+L / Ctrl+F / Ctrl+R | Go to path / filter current folder / refresh |
| Ctrl+A | Select all visible entries |
| F2 / F3 | Rename / preview the selected file |
| F5 / F6 | Copy / move to the other pane |
| F7 / F8 | New folder / delete selected items |

## Build and verify

Use JDK 17 and Android SDK Platform 35. Configure `ANDROID_HOME` or Android Studio’s SDK location.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run a focused check with `./gradlew :app:testDebugUnitTest --tests '*FileOperationsTest'`. The host tests use temporary fixtures for transfer, cancellation, rename, archive round trips, archive paths, split/join and integrity checks. Android lint writes its HTML report to `app/build/reports/lint-results-debug.html`. The root `VERSION` uses the same major, minor and patch encoding as PkLauncher.

## Publish a GitHub release

Install GitHub CLI and sign in with `gh auth login`. Commit your changes, then run `./release.sh` from a clean checkout. The script increments the patch version in `VERSION`, runs the Android tests and lint, builds the APK, and pushes a release commit and annotated tag to `origin`. It uploads the APK and its SHA-256 checksum to a draft before publishing it as the latest release.

After GitHub confirms the new release and both assets, the script deletes older published stable releases with lower numeric versions. It keeps their Git tags, along with drafts, prereleases, and releases with custom tag names. If publishing or cleanup is interrupted, run `./release.sh --resume` from the release commit.

The APK uses Android's local debug signing key, following Nearby's test-release workflow. Keep using the same keystore for every published APK so Android can install future releases as updates.
