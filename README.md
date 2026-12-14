# Soil Scanner Pro — Android App

## Features
- USB OTG soil sensor connection
- Live readings of 8 parameters:
  - Temperature (°C)
  - Moisture (%)
  - EC (µS/cm)
  - pH
  - Nitrogen (mg/kg)
  - Phosphorus (mg/kg)
  - Potassium (mg/kg)
  - Fertility Index (mg/kg)
- Save readings with optional location notes
- View & delete saved readings
- Export data as CSV

## How to Build AAB for Google Play

### Requirements
- Android Studio (Hedgehog or newer)
- JDK 11+

### Steps
1. Open Android Studio → File → Open → select this `SoilScannerPro` folder
2. Wait for Gradle sync to complete
3. Go to Build → Generate Signed Bundle / APK
4. Select **Android App Bundle**
5. Create or choose your keystore (keep it safe!)
6. Select `release` build variant
7. Click Finish → your `.aab` file is ready

### Sensor Protocol Note
The app uses standard Modbus RTU protocol (common for Chinese 8-in-1 soil sensors).
If your sensor uses a different protocol, update `UsbSensorManager.kt`:
- `QUERY_COMMAND` — the hex command to send
- `parseResponse()` — how to decode the bytes

### Package Name
`com.soilscannerpro`
Change in `build.gradle` → `applicationId` if needed.
