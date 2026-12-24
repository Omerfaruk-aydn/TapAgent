# Kalfa

**Cebindeki yapay zekâ telefon ajanı.** Ekranını görür, senin yerine dokunur, yazar, kaydırır.

Kalfa, Android telefonunu doğal dille yöneten açık kaynak bir ajandır. Ekranı bir görüntü dil modeline (Alibaba Qwen-VL / DashScope) gönderir, modelin planladığı adımları Android erişilebilirlik servisiyle uygular.

Hesap girişi yoktur: kendi DashScope API anahtarınızla (token planı) çalışır.

## Durum

Erken geliştirme aşamasında. Kod, imzalı APK ve sürüm notları bu deponun **Releases** bölümünde yayımlanacaktır.

## Nasıl çalışacak

1. `MediaProjection` ile ekran karesi alınır, küçültülmüş JPEG'e çevrilir.
2. Kare, DashScope'un OpenAI-uyumlu `chat/completions` ucuna `qwen3-vl` ailesi + function calling ile gönderilir.
3. Model araç çağrıları döner: `tap`, `swipe`, `type_text`, `key`, `home`, `wait`, `done`.
4. Araçlar erişilebilirlik servisiyle uygulanır; şifre alanları, izin/kuracı pencereleri ve güvenilmeyen paketler reddedilir.
5. Yeni kare alınır, döngü sürer.

## Yol haritası

- [ ] Giriş (ChatGPT) ve WebRTC/sinyalleşme katmanını kaldırmak
- [ ] API anahtarı ve model ayarları ekranı (anahtar Android Keystore'da saklanır)
- [ ] Uygulama içi ajan döngüsü: DashScope istemcisi + araç şeması
- [ ] Marka: isim, ikon, paket adı
- [ ] İmzalı APK ve GitHub Releases ile sürüm yayını (APK + SHA-256 + sürüm notları)
- [ ] Sesli mod (sonraki sürümler)

## Sürümler

Her sürümde imzalı `kalfa.apk`, `kalfa.apk.sha256` ve sürüm notları Releases bölümünde olacak. Sürüm numarası `app/build.gradle.kts` içindeki `versionCode` / `versionName` üzerinden yürür.

## Lisans ve atıf

Kalfa, MIT lisanslı [fundotinc/joyride](https://github.com/fundotinc/joyride) projesinden türetilmiştir (OpenAI Skydive protokolünün Android portu). Upstream telif hakkı ve MIT lisans metni korunacaktır. OpenAI, ChatGPT, Skydive veya Joyride ile bağlantılı değildir; bu adlar ve logolar kullanılmaz.
