# Uyandırma kelimesi ("Hey Ahmet") — tasarım

Hedef: Kullanıcı Ayarlardan ajana bir isim verir (ör. "Ahmet"). Telefon kilitliyken ya da başka uygulamadayken TapAgent arka planda "hey ahmet" ifadesini dinler. Duyunca kısa bir geri bildirim verir, ardından komutu kaydeder ("bana bu videoyu Google'dan araştır") ve ajanı çalıştırır. Uyandırma kelimesi duyulmadan hiçbir ses işlenmez, saklanmaz ve dışarı gönderilmez.

## İlke: uyandırma cihazda, gerisi Alibaba token planında

- **Uyandırma (KWS) telefondadır**: Vosk + küçük Türkçe model (35 MB, Apache-2.0). 7/24 dinleme olduğu için bulut ASR'ına sürekli ses akıtmak token planını ve pili eritir; bu yüzden kabul etmiyoruz.
- **Uyandıktan sonra her şey DashScope (Alibaba token planı)**: komut → ASR, ekran + komut → Qwen-VL, sesli yanıt → Qwen-TTS.
- Google/OpenAI/başka sağlayıcı yok; tek anahtar DashScope API anahtarı (Android Keystore'da).

## Akış

```
Mikrofon (16 kHz mono PCM, halka tampon)
  → KWS (cihazda): "hey <isim>" aranıyor
  → Eşik aşıldı: bip + titreşim, "Dinliyorum…"
  → Komut kaydı: VAD konuşma bitince ya da en çok 10 sn sonra keser
  → DashScope ASR: metin ("bana bu videoyu google'dan araştır")
  → Ajan: ekran karesi + komut → Qwen-VL → araç çağrıları → erişilebilirlik servisi
  → (isteğe bağlı) Qwen-TTS ile sesli özet
```

"bu video / bu konu / bu ekran" gibi gösterimler wake anındaki ekran karesiyle eşleşir; komutla birlikte ekran karesi de modele gönderilir.

## Bileşenler

1. **WakeWordService** — `foregroundServiceType="microphone"` ön plan servisi. Kalıcı bildirim: "TapAgent dinliyor: Hey Ahmet" + "Duraklat".
2. **KWS motoru (cihazda uyandırma):**

| Seçenek | Artı | Eksi | Karar |
| --- | --- | --- | --- |
| Vosk + `vosk-model-small-tr-0.3` (35 MB, Apache-2.0) | Kullanıcının yazdığı isim sözlük/gramer ile verilir, eğitim gerekmez, ücretsiz | Sürekli dinlemede pil ölçülmeli; nadir isimler model sözlüğünde olmayabilir | **v0.2 için seçildi** |
| openWakeWord / microWakeWord (Apache-2.0) | Çok düşük pil, uçta çalışır | Her isim için ayrı model eğitimi (TTS ile sentetik veri) | v0.4: popüler isimler için ön eğitimli modeller |
| Android SpeechRecognizer | Ek model yok | Sürekli arka plan dinleme için uygun değil | yalnızca yedek |
| Bulut streaming ASR (DashScope realtime) | Ek model yok | 7/24 ses akışı token planını sürekli harcar, internet gerekir | reddedildi |

3. **Komut ASR'ı (DashScope):** kayıtlı komut dosyası DashScope ASR modeline gönderilir; model kimliği (`qwen3-asr-flash` / realtime ASR ailesi) uygulama sırasında DashScope model listesinden doğrulanır. Ağ yoksa isteğe bağlı çevrimdışı Vosk ASR yedeği.
4. **VAD:** konuşma bitişini algılar, kaydı erken kapatır (Silero VAD ya da enerji eşiği).
5. **Ajan köprüsü:** tanınan metin + ekran karesi mevcut ajan döngüsüne tek komut olarak girer.
6. **TTS (isteğe bağlı):** Qwen-TTS/CosyVoice ile "Tamam, araştırıyorum" gibi kısa sesli yanıt.

## Ayarlar

- **Ajan adı:** serbest metin, 1-2 kelime (ör. "Ahmet"). Önizleme: "Hey Ahmet".
- **Ön ek:** varsayılan "hey"; istenirse "ok", "ey" ya da tam ifade değiştirilebilir.
- Uyandırma kelimesi aç/kapa, hassasiyet, "sadece şarjdayken dinle", "ekran kapalıyken dinle", bankacılık/ödeme uygulamalarında otomatik duraklat.
- **Test et:** "Hey Ahmet de" → algılanınca "Duyduk!" geri bildirimi.

## İzinler ve Android kısıtları

- `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS` (Android 13+), `INTERNET` (DashScope).
- Android 10+ arka planda mikrofon erişimini kısıtlar; dinleme ön plan servisindedir.
- Android 14+ mikrofon tipi ön plan servisi uygulama ön plandayken başlatılmalıdır; başlatıldıktan sonra arka planda sürer.
- Xiaomi/Huawei/Samsung arka plan servisini kısabilir; uygulama "otomatik başlatma / pil optimizasyonu kapatma" adımlarını gösterir.
- Mikrofon göstergesi sistemdedir; dinleme durumu bildirimde her zaman görünür.

## Gizlilik

- Wake öncesi ses yalnızca halka tamponda tutulur, atılır; cihazdan çıkmaz, diske yazılmaz.
- Wake sonrası yalnızca komut kaydı DashScope ASR'a gider; ses dosyası cihazda saklanmaz.
- "Duraklat" bildirimden tek dokunuşla dinlemeyi durdurur; ana anahtar kapalıyken servis hiç başlamaz.

## Yol haritası

- **v0.2:** Ayarlar ekranı + WakeWordService + Vosk KWS + DashScope ASR + ajanı tetikleme (uçtan uca).
- **v0.3:** Geri bildirim sesi/titreşimi, hassasiyet kalibrasyonu, Qwen-TTS kısa yanıt.
- **v0.4:** openWakeWord/microWakeWord düşük güç modelleri (popüler isimler).

## Ölçülecekler

- "Hey Ahmet" için doğru pozitif oranı ve yanlış tetiklenme: sessiz oda ve gürültülü ortamda 10 dk kayıt.
- 6 saatlik bekleme pil tüketimi (ekran kapalı).
- Uçtan uca gecikme: wake → komut → ASR → ajan başlangıcı.
- Farklı isimlerde ("Mehmet", "Zeynep", "Ayşe") tanıma.
- Wake başına token maliyeti (ASR + Qwen-VL turu).

## Açık riskler

- Vosk gramer destekli anahtar kelime doğruluğu ölçülmeden ürüne alınmayacak; yetersiz kalırsa popüler isimler için openWakeWord modeli eğitilir.
- Nadir isimler küçük Türkçe modelin sözlüğünde olmayabilir: serbest tanıma + fonetik eşleşme ya da "bu isim daha az güvenilir" uyarısı.
- DashScope ASR/TTS model kimlikleri ve token fiyatlandırması uygulama sırasında doğrulanacak.
- Android 14/15/16 hedef SDK ile foreground service kuralları sürüm bazında test edilmeli.
- Marka: "Siri", "Hey Google", "Alexa" gibi algılanan uyandırma kelimeleri kullanılamaz.
