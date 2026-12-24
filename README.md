# TapAgent

**Cebindeki yapay zekâ telefon ajanı.** Ekranını görür, senin yerine dokunur, yazar, kaydırır. "Hey Ahmet" de, işini bitirsin.

TapAgent, Android telefonunu doğal dille yöneten açık kaynak bir ajandır. Ekranı Alibaba'nın görüntü dil modeline (Qwen-VL / DashScope) gönderir, modelin planladığı adımları Android erişilebilirlik servisiyle uygular.

Hesap girişi yoktur: her şey kendi Alibaba DashScope token planınla çalışır (görü, konuşma tanıma, sesli yanıt).

## Durum

Erken geliştirme aşamasında. Kod, imzalı APK ve sürüm notları bu deponun **Releases** bölümünde yayımlanacak.

## Nasıl çalışacak

1. `MediaProjection` ile ekran karesi alınır, küçültülmüş JPEG'e çevrilir.
2. Kare, DashScope'un OpenAI-uyumlu sohbet ucuna Qwen-VL modeli + function calling ile gönderilir.
3. Model araç çağrıları döner: `tap`, `swipe`, `type_text`, `key`, `home`, `wait`, `done`.
4. Araçlar erişilebilirlik servisiyle uygulanır; şifre alanları, izin/kuracı pencereleri ve güvenilmeyen paketler reddedilir.
5. Yeni kare alınır, döngü sürer.
6. **Sesli mod:** Ayarlardan ajana bir isim verilir (ör. "Ahmet"). Telefon arka planda "hey ahmet" ifadesini dinler; duyunca komut DashScope ASR ile yazıya çevrilir ("bana bu videoyu Google'dan araştır") ve ajan ekran bağlamıyla çalışmaya başlar. Tasarım: [`docs/WAKE-WORD.md`](docs/WAKE-WORD.md).

## Sesli asistan ("Hey Ahmet")

- **Uyandırma kelimesi cihazda aranır** (Vosk, ücretsiz, token harcamaz, 7/24 dinleme için pil dostu). Kullanıcı Ayarlardan istediği ismi yazar.
- **Uyandıktan sonra her şey Alibaba token planından:** komut → DashScope ASR, ekran + komut → Qwen-VL, istenirse sesli yanıt → Qwen-TTS.

## Yol haritası

- [ ] Giriş (ChatGPT) ve WebRTC/sinyalleşme katmanını kaldırmak
- [ ] API anahtarı ve model ayarları ekranı (anahtar Android Keystore'da saklanır)
- [ ] Uygulama içi ajan döngüsü: DashScope istemcisi + araç şeması
- [ ] Marka: TapAgent adı, ikon, paket adı
- [ ] Uyandırma kelimesi: Ayarlardan ajan adı ("Hey Ahmet"), arka planda dinleme, DashScope ASR, ajanı başlatma ([tasarım](docs/WAKE-WORD.md))
- [ ] Sesli yanıt: Qwen-TTS (isteğe bağlı)
- [ ] İmzalı APK ve GitHub Releases ile sürüm yayını (APK + SHA-256 + sürüm notları)

## Sürümler

Her sürümde imzalı `tapagent.apk`, `tapagent.apk.sha256` ve sürüm notları Releases bölümünde olacak. Sürüm numarası `app/build.gradle.kts` içindeki `versionCode` / `versionName` üzerinden yürür.

## Lisans ve atıf

TapAgent, MIT lisanslı [fundotinc/joyride](https://github.com/fundotinc/joyride) projesinden türetilmiştir (OpenAI Skydive protokolünün deneysel Android portu). Upstream telif hakkı ve MIT lisans metni korunacaktır. OpenAI, ChatGPT, Skydive veya Joyride ile bağlantılı değildir; bu adlar ve logolar kullanılmaz.
