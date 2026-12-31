# Pro Cam v2.0 — Android APK Project

Complete, error-free native Android project for **Pro Cam** with:
- **Exact High-Accuracy GPS**: Google Play Services `FusedLocationProviderClient` (`PRIORITY_HIGH_ACCURACY`) + hardware `GPS_PROVIDER` fallback + Native Android `Geocoder` for exact street addresses
- **Centered 50% Transparent Map Overlay**: Stitches surrounding OpenStreetMap tiles so your red GPS pin is always dead-center and exact (adjustable 0%–100% transparency, zoom 12–18, Left/Right)
- **Area Photo Label & Presets** + **Transparent Infinity (`∞`) Logo**
- **Embedded EXIF GPS & Date/Time** (`ExifInterface` + binary APP1 encoder)
- **Direct WhatsApp File (Document) Share** (preserves EXIF metadata without compression) + standard WhatsApp Photo share
- **Past Photos Gallery** + Auto-save to `Pictures/ProCam/`

---

## Build `ProCam-v2.0.apk` in 2 Minutes on GitHub (No Android Studio Needed)
1. Unzip `ProCam-Android-APK-Project-v2.zip`.
2. Create a new empty GitHub repo (e.g. `ProCam-v2`).
3. Upload everything inside `ProCam-Android-v2` (if uploading via browser on macOS, press **Cmd + Shift + .** in the file picker so the hidden `.github` folder is visible and included, OR push via Terminal).
4. Open the **Actions** tab → wait ~2 minutes for **Build Pro Cam Android APK** to turn green → click the run → download **`ProCam-v2.0.apk`** directly under **Artifacts**.
5. Install `ProCam-v2.0.apk` on your Android phone and allow **Camera** and **Precise Location**.
