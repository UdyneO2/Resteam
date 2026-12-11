# Browser DEV

1. Upload isi folder ini (termasuk `.github`) ke repo GitHub.
2. Buka tab Actions, tunggu "Build APK" selesai.
3. Unduh artifact `browser-dev-apk`, ekstrak, lalu pasang APK.

## APK rilis bertanda tangan

Jalankan sekali di Codespace, di luar folder repo:

    keytool -genkeypair -keystore ~/release.keystore -alias browser -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 ~/release.keystore

Di GitHub, buka Settings > Secrets and variables > Actions, lalu buat:

- `KEYSTORE_BASE64`: hasil perintah base64
- `KEYSTORE_PASSWORD`: password keystore

Simpan cadangan keystore. Jangan commit ke repo.
