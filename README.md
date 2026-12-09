# SmoothAnim

Samsung One UI için LSPosed modülü: uygulama açma/kapama animasyonlarını hızlandırır, kasmayı azaltır.

## Ne yapar
- `system_server`: pencere / geçiş / animator ölçeğini düşürür (WindowManagerService.getAnimationScale)
- Launcher, SystemUI, system_server: `ValueAnimator` süre ölçeği
- Launcher, system_server: `Animation.getDuration` kısaltılır (minimum 60 ms)
- Opsiyonel: Launcher arka plan blur'unu kapatır (geçiş sırasında GPU yükünü azaltır)

Ayarlar uygulamasından yüzde olarak ayarlanır (varsayılan %70, 10-100 arası).
Geliştirici seçeneklerindeki animasyon ölçeği 0 (kapalı) ise modül dokunmaz.

## Kurulum
1. APK'yı kur, LSPosed > Modüller > SmoothAnim'i etkinleştir.
2. Kapsam: `Sistem Çerçevesi (android)`, `Sistem Arayüzü`, `One UI Home` (otomatik önerilir).
3. Telefonu yeniden başlat.
4. SmoothAnim uygulamasını aç, değerleri ayarla (değişiklik sonrası yeniden başlat).

## Derleme
GitHub'a yükle, Actions > "Build APK" çalışır; çıktı Artifacts altında `SmoothAnim-apk`.
Yerelde: Android SDK + `gradle assembleRelease`.

## Sorun giderme
LSPosed > Günlükler'de `SmoothAnim:` satırlarına bak. Hangi hook'un bulunduğunu/bulunamadığını yazar.
Bu modül One UI 8.5 üzerinde test edilmedi; sınıf adları sürüme göre değişebilir.
