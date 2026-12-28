# UISP Mobile

An independent Flutter field-toolkit project inspired by the general workflow described by the supplied UISP APK and requirements. It is **not** the official Ubiquiti UISP application and does not include Ubiquiti proprietary source code, artwork, or extracted assets.

## Included in this starter release

- Flutter mobile UI branded **UISP Mobile**.
- Android 8.0+ target (minSdk 26).
- Android BLE scan screen using the platform BLE stack via `flutter_blue_plus`.
- UISP controller connection test using HTTPS-capable HTTP client and the `X-Auth-Token` header; token is stored with Android Keystore-backed `flutter_secure_storage`.
- Android TFTP firmware recovery upload: choose a firmware file from the phone, enter the recovery IP, and send a TFTP WRQ followed by DATA blocks.
- GitHub Actions workflow that builds a release APK and publishes it as an Actions artifact.

## Build with GitHub Actions

1. Create a GitHub repository and upload the contents of this folder to its `main` branch.
2. Open **Actions → Build UISP Mobile → Run workflow** (or push a commit).
3. Download the `UISP-Mobile-Android` artifact from the completed workflow. It contains `app-release.apk`.

The workflow uses Flutter stable and builds an unsigned release APK. For Google Play distribution, configure signing and store credentials in GitHub Actions secrets.

## Firmware recovery - read before use

The Recovery screen currently implements the **TFTP client write flow on Android**. It sends `firmware.bin` to the IP address you enter, starting with a TFTP WRQ to UDP port 69, then follows the server's transfer port and block acknowledgements. It does not exploit, bypass, or alter device security.

Important limitations:

- Ubiquiti recovery procedures, IP addresses, accepted filenames, TFTP behavior, and image formats differ by exact product and hardware revision. `192.168.1.20` is only a commonly encountered default, not a universal value.
- The profile selector is currently informational; it does **not** verify image compatibility. The generic TFTP transfer cannot determine whether a firmware image is correct.
- The operator must obtain firmware from the device vendor and verify the exact model, board revision, region, and image type before sending it. An incorrect image can brick a device.
- Keep the phone on the device's recovery network and prevent Android from switching to mobile data. Some phones may need a manual static IPv4 address and a Wi-Fi network without internet access.
- A successful TFTP transfer only confirms file delivery, not successful flashing or boot. Wait for the device to reboot and verify it independently.
- Recovery upload is Android-only in this starter project. iOS TFTP support is not implemented.

## UISP API

The Controller page currently tests `GET /nms/api/v2.1/devices` with `X-Auth-Token`. UISP API routes and authentication requirements may vary by release. Check your own controller's Swagger page at `/nms/api-docs/` and adapt the API client before relying on it operationally. This starter does not yet implement the full UISP device-management surface (configuration writes, outage workflows, alignment, or SSO).

## BLE and local discovery

BLE scan lists nearby advertisements. It does not yet provision devices or implement a vendor-specific GATT protocol. LAN-wide device discovery and device-specific local HTTP management are not implemented in this starter.

## Security notes

- Use HTTPS for controller URLs. Avoid exposing the API token or sharing logs that contain credentials.
- Android secure storage is used for the API token. Do not hardcode tokens in source control.
- Android permissions are limited to networking, Bluetooth/nearby devices, and wake lock; contacts permission is intentionally omitted.

## License

Project scaffolding and original code are provided for modification. Ubiquiti, UISP, and product names are trademarks of their respective owners. This project is independent and unaffiliated.
