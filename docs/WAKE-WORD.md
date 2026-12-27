# Uyandırma kelimesi ("Hey <isim>") — tasarım ve uygulama

Kullanıcı Ayarlardan ajana bir isim verir (varsayılan "Ahmet", ön ek "hey"). Telefon kilitliyken ya da başka uygulamadayken TapAgent ön plan servisinde "hey ahmet" ifadesini dinler. Duyunca bip + titreşim ile geri bildirim verir, komutu kaydeder ve ajanı çalıştırır.

## Kararlar

- **Vosk kaldırıldı.** APK'ya model gömülmez, 35 MB indirme ve ek bakım yoktur.
- **Uyandırma:** Android'in kendi konuşma tanıması (`SpeechRecognizer`, tr-TR, kısmi sonuçlar): önce cihaz-içi çevrimdışı tanıma (`createOnDeviceSpeechRecognizer`, `EXTRA_PREFER_OFFLINE`); cihaz-içi tanıma yoksa, oluşturulamazsa, Türkçe dil hatası verirse ya da hiç hazır olamadan üst üste hata verirse (ör. dil paketi yok) sistem tanımasına (`createSpeechRecognizer`) düşülür. Manifestte Android 11+ paket görünürlüğü için `android.speech.RecognitionService` `<queries>` girdisi vardır. Model zaten işletim sisteminin tanıma servisindedir; uygulama yalnızca sürekli tanıma oturumlarını yönetir ve metni kendi eşleştiricisinden geçirir.
- **Uyandıktan sonra ASR:** Qwen-Audio-Realtime (`qwen-audio-3.0-realtime-plus`) Token Plan WebSocket üzerinden. Çıktı yalnızca metindir; VAD kapalıdır, kaydı uygulamanın enerji VAD'ı keser ve commit atar.
- **Karar:** `deepseek-v4.1-flash`, akışlı, `enable_thinking: false`, araç çağrılarıyla. İlk dikey dilimde uyandırma sonrası tek ses modeli bütçeyi korumak için sessiz modda çalışır; sesli yanıt (TTS) sonraki sürümdedir.
- **Uçlar:** `https://token-plan.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1` (sohbet), `wss://token-plan.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime` (ses). Ayarlardan değiştirilebilir.
- **Gecikme hedefi:** uyanıştan ilk eyleme ~1.0-1.4 s. `tools/latency_probe.mjs` ile gerçek TTFT/RTT ölçülür; hedef ölçüme bağlıdır.

## Akış

```
Mikrofon (sürekli, ön plan servisi "microphone")
  → Sistem konuşma tanıması (önce on-device; yoksa sistem, tr-TR, partial results)
  → WakePhraseMatcher + WakeGate
      "hey ahmet youtube'u aç" → COMMAND("youtube'u aç")   (kısmi sonuçlar + sessizlik / final)
      "hey ahmet"              → CAPTURE                    (duraklama / final, kalan yok)
  → Bip + titreşim, bildirim "Dinliyorum…"
  → CAPTURE: PcmRecorder 16 kHz mono → EnergyVad (3 parça ön tampon) → RealtimeAsrClient
      session.update → session.updated → input_audio_buffer.append* → commit
      → conversation.item.input_audio_transcription.completed { transcript }
  → Özel komut eşleşmesi (yerel) → değilse deepseek-v4.1-flash → araçlar
  → Erişilebilirlik servisi eylemleri → sonuç özeti → dinlemeye dön
```

## Bileşenler

| Sınıf | Görev |
| --- | --- |
| `wake/WakePhrase.kt` | Türkçe normalizasyon (İ/I, aksan, noktalama), ön ek + isim eşleşmesi, küçük yazım hatası toleransı (Levenshtein), kalan komutu ayırma |
| `wake/WakeGate.kt` | Kısmi/final sonuçlardan COMMAND / CAPTURE / WAIT kararı; 1200 ms sessizlik ve 1500 ms duraklama eşikleri |
| `wake/SpeechWakeEngine.kt`, `wake/WakeRecognizerPolicy.kt` | Cihaz-içi tanıma önceliği, sistem tanıması yedeği (dil hatası ya da üst üste 2 hata), kısmi sonuç, hata sonrası artan gecikmeyle yeniden başlatma, durum bildirimi (`listening` / `listening_system`) |
| `audio/PcmRecorder.kt`, `EnergyVad.kt`, `CommandCapture.kt` | Komut kaydı, konuşma başı/sonu, realtime oturumuna akış ve commit |
| `net/RealtimeAsrClient.kt`, `RealtimeProtocol.kt` | Token Plan WebSocket oturumu, olay ayrıştırma, 8 s transkript bekleme |
| `net/DecisionClient.kt`, `DecisionProtocol.kt` | SSE akışı, araç çağrısı birleştirme, ilk token işareti |
| `agent/TapAgent.kt`, `AgentTools.kt`, `CustomCommandMatcher.kt` | Model döngüsü, araç şeması, özel komutlar, `LatencyTrace` |

## Ayarlar

- **Ajan adı** (serbest metin) ve **ön ek** (varsayılan "hey"; boşsa yalnızca ad).
- **Uyandırma aç/kapa**, **sadece şarjdayken dinle**.
- **API anahtarı** (Android Keystore, AES-GCM), **modeller**, **uç noktalar**, **en çok ekran adımı**.

## İzinler ve Android kısıtları

- `RECORD_AUDIO`, `POST_NOTIFICATIONS` (Android 13+), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `INTERNET`, `ANSWER_PHONE_CALLS`.
- Android 12+ arka plan mikrofon başlatmayı kısıtlar: servis uygulama ön plandayken başlatılır, sonra arka planda sürer. Bildirimden "Duraklat" ile durdurulur.
- Üretici pil kısıtları (Xiaomi/Huawei/Samsung) için ayarlarda yönlendirme vardır.
- Cihaz-içi tanıma Türkçe desteklemiyorsa ya da üst üste 2 hata verirse sistem tanıması varsa ona düşülür (bildirimde `Dinliyor (sistem tanıması)`); iki yol da yoksa motor `STATE_LANGUAGE` / `STATE_UNAVAILABLE` bildirir; uygulama sessizce başarısız olmaz.

## Gizlilik

- Uyandırma öncesi ses uygulama tarafından kaydedilmez, diske yazılmaz, Token Plan'a gönderilmez. Cihaz-içi modda sistem tanıma servisi cihaz içinde çalışır (`EXTRA_PREFER_OFFLINE`); sistem yedeğinde tanıma servisi ağ kullanabilir.
- Uyandırma sonrası yalnızca komut kaydı Token Plan'a gider; dosya saklanmaz.
- API anahtarı Android Keystore'daki cihaza özgü anahtarla şifrelenir; bildirim ve loglarda görünmez.

## Ölçülecekler ve açık riskler

- Sistem tanıma servisinin sürekli yeniden başlatma döngüsünde pil tüketimi ve doğru pozitif oranı cihazda ölçülmeli.
- Bazı üreticiler `createOnDeviceSpeechRecognizer` için dil paketi indirmeyi gerektirir; cihaz-içi tanıma yoksa sistem tanıması yedeği devreye girer (ağ kullanabilir) ve bildirimde belirtilir.
- Android 12-16 arasında foreground service ve `ANSWER_PHONE_CALLS` davranışı cihazda test edilmeli.
- Gerçek TTFT/RTT Token Plan anahtarıyla `tools/latency_probe.mjs` çalıştırılarak ölçülmeli; prob `latency-report.json` raporuna karşılaştırmayı yazar, 1 s hedefi buna bağlı.
- İsim yazımı serbesttir; nadir isimlerde sistem tanıması ismi farklı yazabilir (bulanık eşleşme bunu kısmen karşılar).
