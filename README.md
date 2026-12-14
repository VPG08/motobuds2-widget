# Moto Buds 2 Direct Bluetooth Widget (Samsung Galaxy S20+)

Standalone Android home screen widget that connects directly to Moto Buds over Bluetooth RFCOMM (no KWGT, no Tasker, no Accessibility screen flash).

## Build the APK for Free in the Cloud (No PC Required)
1. Create a free repository on GitHub (e.g., `motobuds2-widget`).
2. Extract this zip and upload all files (including the `.github/workflows/build-apk.yml` folder) to the repository.
3. Open the **Actions** tab on GitHub -> click **Build MotoBuds2 Widget APK** -> wait ~2 minutes.
4. Download the **MotoBuds2Widget-APK** artifact, unzip it, and install `app-debug.apk` on your Samsung S20+.
5. Open the app once to grant **Nearby devices** (Bluetooth) permission, then add the **Moto Buds 2 Widget** (4x2) to your One UI home screen.

## Troubleshooting Moto Buds 2 Firmware Opcodes
Open the **Moto Buds 2 Widget** app and tap **Refresh Battery** or **ANC** to inspect the **Bluetooth RFCOMM Debug Log**. It prints every discovered Motorola RFCOMM UUID and raw hex response from your earbuds so any Gen 2 opcode differences can be updated in `MotoBudsProtocol.kt`.
