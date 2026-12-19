# Rec Play

Record taps, scrolls and typing in your browser (or any app) and play them back.

Records from the accessibility event stream instead of covering the screen, so your
swipes reach the app normally and nothing freezes while you record.

## Build the APK without a PC (GitHub)
1. Create a free GitHub account and a new empty repository.
2. Upload every file and folder of this project (keep `.github/workflows/build.yml`).
3. Open the repository's Actions tab, run "Build APK" (it also runs on every upload).
4. When it finishes, open the run and download the artifact `RecPlay-debug-apk`.
5. Unzip it and install `app-debug.apk` on the phone (allow "install unknown apps").

## Build with Android Studio
Open this folder, wait for the Gradle sync, then Build > Build APK(s).

## First run
1. Open Rec Play > "Open accessibility settings" > turn Rec Play on.
   If it is greyed out (Android 13+): Settings > Apps > Rec Play > three dots > Allow restricted settings.
2. Use the floating panel: REC, do the job, STOP. PLAY repeats it.

## Known limits
- Replays by finding buttons by their id/text, so the same page language and layout is needed.
- Scrolls are replayed as swipes of the same direction and distance, not the exact finger path or speed.
- Pressing Enter on the keyboard is not captured; tap the on-screen button/suggestion instead.
- Password fields are never recorded.
- Native file pickers work if the file names are the same each time.
