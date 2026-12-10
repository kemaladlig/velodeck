# VeloDeck

Telefonunu (Android) bilgisayarına (Windows 10/11) **sıfır reklam, sıfır kalite sınırı ve tamamen yerel ağ/USB** üzerinden bağlayan kablosuz/kablolu kontrol merkezi.

## Özellikler

- **Direksiyon (Race Mode):** 100 Hz jiroskop/sensör füzyonu, kademeli analog pedal, **vJoy üzerinden gerçek DirectInput Direksiyon** (Forza Horizon / Motorsport & ETS 2 uyumlu) veya **ViGEmBus Xbox 360** seçeneği.
- **Özel Profiller & Elle Tepki Eğrisi:** Kayıtlı özel profiller, PC ↔ Telefon çift yönlü senkronizasyon, JSON paylaşım/içe aktarım ve 4 noktalı sürüklenebilir PCHIP tepki eğrisi editörü.
- **Opsiyonel Yarış Araçları:** Fiziksel ses tuşlarıyla vites (paddle shifter), Forza UDP 5300 canlı Telemetri HUD (devir LED + vites + hız) ve redline/ABS titreşimi.
- **Xbox 360 Gamepad:** Çift analog çubuk, D-pad, analog tetikler ve tam tuş desteği.
- **Uzak Ekran, Touchpad & Makro Deck:** Çoklu monitör canlı ekran yayını, 144 Hz yumuşatılmış fare, Türkçe Unicode yazı girişi, medya/sistem kısayolları, çift yönlü pano senkronizasyonu ve zamanlı PC kapatma.
- **Sistem Monitörü (Opsiyonel):** CPU, RAM, NVIDIA GPU, disk, ağ hızı ve en çok bellek kullanan işlemler.
- **Sınırsız Sanal Kamera & Telefon Dosya Gezgini:** 720p/1080p 30–60 FPS **OBS Virtual Camera** akışı ve çift yönlü sınırsız dosya aktarımı.

## Hızlı Kurulum

### 1. Tek Satırla PC Kurulumu (Windows PowerShell)

```powershell
irm https://raw.githubusercontent.com/kemaladlig/velodeck/main/pc/bootstrap.ps1 | iex
```

Veya [GitHub Releases](https://github.com/kemaladlig/velodeck/releases) sayfasından `VeloDeck-v*-Paket.zip` dosyasını indirip klasöre çıkarın ve `VeloDeck_Kur.bat` çalıştırın.

### 2. Android APK Kurulumu

- [GitHub Releases](https://github.com/kemaladlig/velodeck/releases) sayfasından `VeloDeck-v*.apk` dosyasını indirip kurun (veya USB ile PC panelinden **APK Kur** butonunu kullanın).
- Yeni sürümlerde PC panelindeki **Güncelleme** butonu ve Android uygulamasındaki **Güncelleme Kontrol** üzerinden ayarlarınız/profilleriniz silinmeden güncelleyebilirsiniz.

## Forza Horizon / Motorsport için Gerçek Direksiyon (vJoy)

1. Windows 11 uyumlu **vJoy 2.1.9.1** sürücüsünü kurun.
2. VeloDeck PC panelinde **Direksiyon & Kol → DirectInput Direksiyon (vJoy)** seçip **vJoy Etkinleştir & Yapılandır** butonuna tıklayın (VeloDeck sanal Xbox 360 kolunu otomatik gizler).
3. Steam kullanıyorsanız Forza Özellikler → Kontrolcü → **Steam Girdisini Devre Dışı Bırak** seçin.
4. Oyun içi **Kontroller → Direksiyon (Wheel)** sekmesinde klavyeden **Sağ Ok** ile **Özel Direksiyon Profili 1** açıp paneldeki **3sn** test butonlarıyla eksenleri kolayca atayın.

## Gizlilik & Güvenlik

- **Tamamen Yerel:** Tüm trafik yalnızca ev Wi-Fi ağınız veya USB ADB köprüsü üzerinden akar; bulut sunucusu veya telemetri yoktur.
- **Yerel Yönetim & Eşleştirme:** PC paneli yalnızca `127.0.0.1` üzerinden erişilebilir, PIN denemeleri hız sınırlıdır (`5` hatalı denemede `60 sn` kilit) ve cihaz anahtarları SHA-256 hash ile saklanır.
- **Otomatik Başlatma Yok:** Windows açılışına kayıt eklemez; tepsiden **Çıkış** deyince tamamen kapanır.
