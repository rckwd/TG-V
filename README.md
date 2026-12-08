# TG-V (Tong Gandeng - Volume) 🔇📱

Aplikasi Android *rootless* untuk mengecilkan volume HP di bawah batas minimum standar (hingga **-30 dB**) menggunakan **Android DynamicsProcessing API**, lengkap dengan **Floating Overlay Bubble** yang bisa digeser di layar.

## ✨ Fitur
- **Ultra Quiet Gain (-30 dB s/d 0 dB)**: Mengecilkan suara media/aplikasi jauh lebih pelan dari level 1 volume bawaan HP.
- **Preset Instan**: Tombol cepat `-30 dB`, `-20 dB`, `-10 dB`, dan `0 dB` (normal).
- **Floating Bubble**: Gelembung melayang yang bisa digeser dan diketuk untuk membuka mini-slider tanpa keluar dari aplikasi lain.
- **Auto-Build APK via GitHub Actions**: Tinggal upload ke repository GitHub, APK otomatis di-compile di tab **Actions**.

## 🚀 Cara Build APK di GitHub
1. Ekstrak file `TG-V.zip` sehingga muncul folder `TG-V`.
2. Buat repository baru di GitHub (misalnya `TG-V`), lalu upload seluruh isi folder `TG-V` (pastikan folder tersembunyi `.github/workflows/build.yml` ikut ter-upload).
3. Buka tab **Actions** di repository GitHub kamu, tunggu proses *Build TG-V Debug APK* selesai (centang hijau).
4. Klik workflow yang selesai, scroll ke bagian **Artifacts**, lalu download **`TG-V-debug`** dan install file `.apk`-nya di HP Redmi kamu.

## ⚙️ Catatan Penting untuk HP Redmi / MIUI
- **Izin Overlay**: Saat menekan tombol *Munculkan Floating Bubble*, izinkan **Tampilkan di atas aplikasi lain** untuk **TG-V** (jika diblokir MIUI pada APK sideload, buka *Info Aplikasi > Opsi lainnya di pojok kanan atas > Izinkan setelan terbatas*).
- **Penghemat Baterai**: Masuk ke *Info Aplikasi > Penghemat baterai > Pilih **Tanpa pembatasan*** agar peredam suara tidak dimatikan sistem saat layar mati.
