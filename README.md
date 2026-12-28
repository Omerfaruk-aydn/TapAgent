# TapAgent

**Cebindeki sesli telefon ajanı.** "Hey Ahmet, YouTube'u aç" dersin; telefon seni dinler, komutu anlar, ajan ekranda senin yerine dokunur, yazar, kaydırır.

TapAgent, Android 12+ (API 31) telefonlarda çalışan açık kaynak bir ajandır. Uyandırma kelimesi iki yolla aranır: isteğe bağlı **Yerel ses modeli** (Vosk `vosk-model-small-tr-0.3`, 36 MB, uygulama içinden indirilir) kuruluysa hem uyandırma hem komut yazıya çevirme tamamen telefonda (çevrimdışı) yapılır, ses cihazdan çıkmaz. Kurulu değilse cihazın kendi konuşma tanıması kullanılır: önce cihaz-içi (çevrimdışı) tanıma denenir; cihaz-içi tanıma yoksa, oluşturulamazsa, Türkçe dil hatası verirse ya da üst üste hata verirse cihazın sistem tanımasına düşülür (ağ kullanabilir). Uyandıktan sonra yerel model kuruluysa komut da cihazda Vosk ile yazıya çevrilir; değilse komut Alibaba Token Plan'ın gerçek zamanlı ses modelinden geçer. Kararı `deepseek-v4.1-flash` verir, eylemleri Android erişilebilirlik servisi uygular. Hesap girişi yoktur; tek bir Token Plan API anahtarı yeterlidir.

## Nasıl çalışır

```
Mikrofon (sürekli, ön plan servisi)
  → Uyandırma (iki motor):
      • Yerel ses modeli kuruluysa: Vosk (vosk-model-small-tr-0.3) tamamen cihazda; tr-TR, kısmi sonuç
      • Kurulu değilse: Android SpeechRecognizer (önce on-device çevrimdışı; yoksa sistem tanıması; tr-TR, kısmi sonuç)
      "hey ahmet youtube'u aç"  → uyanır, kalan metin komut olur
      "hey ahmet"               → uyanır, mikrofon komut kaydına devredilir
      (yerel model kısa ön eki düşürürse "ahmet" tek başına da uyandırır)
  → Bip + titreşim, bildirim: "Dinliyorum…"
  → Komut kaydı: 16 kHz mono PCM + enerji VAD (3 parça ön tampon, konuşma bitince keser)
  → Komut metni: yerel model kuruluysa cihazda Vosk; değilse Qwen-Audio-Realtime (Token Plan WebSocket, manuel commit)
  → Yerel özel komut eşleşmesi (API çağrısı yok)
  → deepseek-v4.1-flash (akış + araç çağrıları, düşünme kapalı) → araçlar
  → open_app / open_url / answer_call / see_screen / tap / swipe / type_text / press_key / wait / finish
  → Gecikme izi (wake → kayıt → ilk token → ilk eylem) bildirimde ve ayarlarda
```

### Araçlar

| Araç | Ne yapar |
| --- | --- |
| `open_app` | Yüklü uygulamayı görünen adına göre açar (`AppCatalog` + bulanık ad eşleşmesi) |
| `open_url` | `http/https` adresini varsayılan tarayıcıda açar |
| `answer_call` | Çalan gelen aramayı cevaplar (`ANSWER_PHONE_CALLS` izniyle, `TelecomManager`) |
| `see_screen` | Erişilebilirlik servisiyle ekran görüntüsü alır (en çok 1024 px, JPEG %70) |
| `tap`, `swipe` | Erişilebilirlik hareketiyle dokunur / kaydırır |
| `type_text` | Odaktaki metin alanına yazar |
| `press_key` | `back`, `home`, `recents` |
| `wait` | En çok 5000 ms bekler |
| `finish` | Döngüyü bitirir, kısa özet döner |

## Ayarlar

Ayarlar ekranından değiştirilebilenler:

- **Ajan adı ve ön ek:** uyandırma ifadesi (varsayılan `hey` + `Ahmet`); önizleme "Hey Ahmet".
- **Yerel ses modeli (çevrimdışı):** Vosk `vosk-model-small-tr-0.3` (36 MB, Apache 2.0) uygulama içinden indirilip uygulamanın özel klasörüne kurulur; kuruluyken uyandırma ve komut yazıya çevirme tamamen telefonda yapılır. Kartta durum satırı (kurulu değil / indiriliyor % / kurulu) ve **Modeli indir** / **Modeli sil** düğmeleri bulunur.
- **Token Plan API anahtarı:** Android Keystore'daki AES-GCM anahtarıyla şifrelenip saklanır (düz metin değil).
- **Modeller ve uç noktalar:** karar modeli (`deepseek-v4.1-flash`), gerçek zamanlı model (`qwen-audio-3.0-realtime-plus`), sohbet tabanı ve WebSocket adresi.
- **Dinleme:** uyandırma aç/kapa, sadece şarjdayken dinle.
- **Ekran ajanı:** en çok adım sayısı (1-20, varsayılan 8); ajan dinlerken ya da komut çalışırken ekranda görünen, dokunduğu/kaydırdığı/yazdığı yere süzülen **Ajan imlecini göster** anahtarı (varsayılan açık).
- **Özel komutlar:** yerelde eşleşen "şunu söyle → uygulamayı/adresi aç" kuralları; eklenip silinebilir, API harcamaz.

## İzinler ve cihaz kısıtları

- `RECORD_AUDIO`, `POST_NOTIFICATIONS` (Android 13+), `ANSWER_PHONE_CALLS` (isteğe bağlı), `INTERNET`, `FOREGROUND_SERVICE_MICROPHONE`.
- Ekran eylemleri için **TapAgent Controls** erişilebilirlik servisi açılmalıdır.
- Uyandırma ön plan servisindedir; Android 12+ arka planda mikrofon başlatmayı kısıtlar, servis uygulama ön plandayken başlatılır.
- Xiaomi/Huawei/Samsung gibi üreticiler arka plan servisini kısabilir; pil optimizasyonu kapatma adımları ayarlar ekranında anlatılır.
- Manifestte Android 11+ paket görünürlüğü için `<queries>` içinde `android.speech.RecognitionService` vardır. Cihazda cihaz-içi (çevrimdışı) tanıma varsa o kullanılır; yoksa, Türkçe dil paketi eksikse ya da cihaz-içi tanıma üst üste hata veriyorsa cihazın sistem tanımasına düşülür (bildirimde "sistem tanıması" yazar, ağ kullanabilir). Cihazda hiç konuşma tanıma servisi yoksa uygulama "Cihazda konuşma tanıma servisi yok" durumunu gösterir. Yerel ses modeli kurulduğunda uyandırma ve komut tanıma için bu tanıma servisleri kullanılmaz; modelin indirilmesi bir kez internet ister (yaklaşık 37 MB), sonrası çevrimdışıdır.

## Gizlilik

- Uyandırmadan önceki ses uygulama tarafından kaydedilmez, diske yazılmaz, Token Plan'a gönderilmez. Yerel ses modeli kuruluyken bu ses de tamamen cihazda (Vosk) işlenir. Kurulu değilse yalnızca sistem konuşma tanıma servisinde işlenir; cihaz-içi tanımada ses cihazdan çıkmaz, cihaz-içi tanıma yoksa kullanılan sistem tanıması ağ kullanabilir.
- Uyandıktan sonra yerel ses modeli kuruluysa komut kaydı cihazda Vosk ile yazıya çevrilir ve Token Plan'a ses gitmez; model kurulu değilse yalnızca komut kaydı Token Plan'a gider. Ses dosyası hiçbir durumda saklanmaz.
- API anahtarı Android Keystore ile şifrelenir; loglara yazılmaz.

## Geliştirme

Gereksinimler: JDK 17, Android SDK 35, Gradle 8.11.1 (depoda wrapper var). `JAVA_HOME` ve `ANDROID_HOME` tanımlı olmalı.

```sh
./gradlew testDebugUnitTest          # birim testleri (saf mantık katmanı)
./gradlew assembleDebug              # app/build/outputs/apk/debug/app-debug.apk
./gradlew lintDebug                  # statik kontroller
```

Release imzalama ortam değişkenleriyle yapılır (`TAPAGENT_KEYSTORE`, `TAPAGENT_KEYSTORE_PASSWORD`, `TAPAGENT_KEY_ALIAS`, `TAPAGENT_KEY_PASSWORD`); keystore ve şifreler depoya girmez.

### Gecikme ölçümü

`tools/latency_probe.mjs`, Token Plan'a gerçek istek atıp sohbet modelinin ilk token (TTFT) ve toplam süresini, gerçek zamanlı modelin oturum açılış ve commit→transkript süresini ölçer; birden çok karar modelini karşılaştırır, uyanış sonrası alt sınırı hedefle kıyaslar ve JSON rapor yazar:

```sh
TAPAGENT_API_KEY=... node tools/latency_probe.mjs
# birden çok karar modelini ölçüp karşılaştırmak için:
TAPAGENT_API_KEY=... TAPAGENT_CHAT_MODELS=deepseek-v4.1-flash,qwen3.8-flash node tools/latency_probe.mjs
```

Ortam değişkenleri: `TAPAGENT_API_KEY` (zorunlu); `TAPAGENT_CHAT_MODEL` (varsayılan `deepseek-v4.1-flash`); `TAPAGENT_CHAT_MODELS` (virgülle en çok 4 model; verilirse `TAPAGENT_CHAT_MODEL` yerine kullanılır ve `chat model karşılaştırması:` satırı basılır); `TAPAGENT_REALTIME_MODEL` (varsayılan `qwen-audio-3.0-realtime-plus`); `TAPAGENT_CHAT_URL`, `TAPAGENT_REALTIME_URL` (uç noktayı değiştirmek için); `TAPAGENT_SAMPLES` (varsayılan 3, 1-10 arası); `TAPAGENT_PCM` (ham 16 kHz mono s16le dosyası; verilmezse 700 ms'lik ton üretilir); `TAPAGENT_REPORT` (rapor dosyası, varsayılan `latency-report.json`; `.gitignore` dışındadır).

Rapor (`latency-report.json`): `chat.models[model].ttftMs/totalMs/runs`, `chat.modelComparison`, `chat.fastestTtftModel`, `realtime.transcriptMs` (+ `connectMs`, `readyMs`, `runs`), `comparison` (`realtimeTranscriptMedianMs`, `chatTtftMedianMs`, `chatTtftModel`, `estimatedPostWakeMinMs`, `meetsTargetMax`, `formula`) ve `endpoints` (sorgu parametresiz; API anahtarı rapora yazılmaz). Prob ayrıca çıktıya `karşılaştırma:` satırını basar: realtime commit→olay medyanı + en hızlı chat TTFT medyanı = uyanış sonrası alt sınır, hedef 1000-1400 ms.

Hedef: uyanıştan eyleme ~1.0-1.4 s. **Canlı ölçüm (27 Aralık 2026 — ayrıntılar `docs/LATENCY.md`, sanitize rapor `docs/latency-report-live.json`):** `deepseek-v4.1-flash` medyan TTFT **827 ms** / toplam **921 ms** (3 örnek: 1179/827/380 ms); realtime `qwen-audio-3.0-realtime-plus` bağlantı 194 ms, oturum hazır 493 ms, commit→`completed` **616 ms** (2 örnek; ton PCM'de metin boş). Uyanış sonrası alt sınır: 616 + 827 = **1443 ms** (hedef 1000-1400 ms, 43 ms üstünde). Anahtar olmadan prob çalışmaz (`TAPAGENT_API_KEY`). Probun anahtarsız sözleşme testleri: `node --test tools/latency_probe.test.mjs` (gerçek uç noktaya istek atmaz; `TAPAGENT_CHAT_URL` ve `TAPAGENT_REALTIME_URL` ile sahte yerel chat SSE + realtime WebSocket sunucularına yönlendirir; raporu geçici dizine yazar).

### Doğrulama

```sh
node --test tools/latency_probe.test.mjs   # prob sözleşmesi: anahtarsız hata + sahte yerel sunucularla anahtarlı ölçüm
node --test tools/latency_probe.redteam.test.mjs  # prob sertleştirme: hatalı girdi, askıda kalan sunucu, sorgu parametreli URL
node --test tools/latency_probe.redteam2.test.mjs  # prob ikinci kırmızı takım: commit sonrası kapanan realtime soketi, sessiz askı
node --test tools/latency_probe.redteam3.test.mjs  # prob üçüncü kırmızı takım: düz metin hata, null çerçeve, #fragment, close el sıkışması
node tools/verify_repo.mjs                 # git: temiz ağaç, adım commit'leri, HEAD == origin/main, v0.2.0 etiketi, belgeler
node tools/verify_release.mjs              # GitHub Release v0.2.0: asset indir, SHA-256 karşılaştır, apksigner --print-certs
```

`tools/verify_release.mjs` ağa bağlıdır (`gh` CLI ve `gh auth`), JDK 17 (`JAVA_HOME` ya da `D:/Android/jdk17`) ve Android SDK build-tools (`ANDROID_HOME`/`ANDROID_SDK_ROOT` ya da `D:/Android/Sdk`) gerektirir. `tools/verify_repo.mjs` çalışma ağacının temiz ve `HEAD`'in `origin/main` ile aynı olmasını ister; önce commit + push gerekir.

## Sürüm 0.2.0

- **Cihaz-içi Türkçe ses modeli (yeni):** Uyandırma ve komut yazıya çevirme artık isteğe bağlı olarak tamamen telefonda yapılabilir. Ayarlardaki **Yerel ses modeli (çevrimdışı)** kartından Vosk `vosk-model-small-tr-0.3` (36 MB, Apache 2.0; `vosk-android` 0.3.75) indirilip uygulamanın özel klasörüne kurulur (indirme ilerlemesi, iptal ve silme desteklenir; model silinince sistem tanımasına dönülür). Model kuruluyken `VoskWakeEngine` 16 kHz PCM akışını cihazda Vosk'a besler (bildirim: "Dinliyor (yerel model): “…”"), uyandıktan sonra komut `LocalCommandCapture` ile yine cihazda yazıya çevrilir — Token Plan'a ses gitmez, API anahtarı yalnızca karar turu için kullanılır. Bu modda API anahtarı boşsa bile uyandırma ve komut yazıya çevirme çalışır.
- **Yerel uyandırma toleransı:** Küçük Vosk modeli kısa ön eki düşürebiliyor ("hey ahmet" → "ahmet"); yerel motorda çok kelimeli uyandırma ifadesinin son kelimesi (ad) tek başına duyulunca da uyanılır (`WakeGate(allowLastNameOnly = true)`), sistem tanıması ifadeyi aynen arar.
- **Küçük APK:** Vosk + JNA yerel kütüphanelerinden yalnızca `arm64-v8a` ve `armeabi-v7a` paketlenir (diğer ABI'ler kaldırıldı; debug APK 55,7 MB → 34,1 MB).
- **Teşhis:** `ACTION_TRANSCRIBE` (`--es pcm <dosya>`) bir PCM dosyasını yerel modelle yazıya döküp sonucu bildirir ve `TapAgent: yerel transkript: …` loglar.
- **Testler:** `VoskTranscriptTest` 6, `VoskModelStoreTest` 8, `WakeGateTest` 10 (4 yeni isim-yalnız testi); toplam 148 birim testi (34 suite), 17 Node prob testi.
- **Cihazda doğrulandı (Redmi Note 10S, MIUI 14 / Android 13, debug paketi):** Model uygulama içinden indirilip kuruldu (`files/vosk-model-tr`, 57,5 MB; kart "Kurulu"). `ACTION_TRANSCRIBE` ile: "youtube aç" → "youtube aç"; "hey ahmet" → "ahmet"; "atlas" → "atlas"; "hey atlas" → "atlas"; "hey" (tek başına) → "hey"; "google aç" → "kaç" (küçük modelin sınırı). Yerel motor dinlemeye başladı: logcat `uyandırma motoru: yerel Vosk modeli (çevrimdışı)`, `bip akışı susturuldu stream=5`, `yerel uyandırma başladı (Vosk tr)`.

## Sürüm 0.1.9

- **Dinleme sesi düzeltmesi ("dıdın dıdın"):** Uyandırma motoru her sessiz oturumdan sonra (`NO_SPEECH_DETECTED` / `ONLINE_NO_PROGRESS`, ~4,5-5 sn) `SpeechRecognizer`'ı yok edip ~90 ms sonra yeniden başlatıyordu; Google'ın konuşma tanıma servisleri (Speech Services by Google / `GoogleTTSRecognitionService` ve Android System Intelligence / AiAi) her oturum başında iki kısa bip (`raw/failure` + `raw/open`) çalıyor ve ses politikası bu bipleri `USAGE_NOTIFICATION_EVENT` ile bildirim akışına (`STREAM_NOTIFICATION`) yönlendiriyor. Cihazdaki APK dex incelemesi bipleri susturan çalışan bir intent eki olmadığını gösterdi (`com.google.recognition.extra.MUTE_AUDIO_BEEPS` eki `raw/failure` bipini etkilemiyor, belgelenmiş bir ek değil; `WakeRecognizerIntent` yalnızca dil/kısmi sonuç/çevrimdışı eklerini kurar). Çözüm: yeni `ListeningSoundMuter` + `AndroidStreamControl` dinleme süresince bu akışı `AudioManager.ADJUST_MUTE` ile susturur (ROM mute bayrağını işlemezse ses seviyesini 0'a çekip önceki seviyeyi saklar), dinleme durunca eski hâline döndürür; kullanıcının zaten sessiz/kısık ayarına dokunmaz. Süreç susturma sırasında çökerse ya da force-stop edilirse durum `SharedPreferences`'a yazılır; bir sonraki açılışta (`TapAgentService.onCreate`, servis çalışmıyorken `MainActivity.onCreate`) `healStale()` akışı geri açar (`ListeningSoundMuterTest` 8 test, `WakeRecognizerIntentTest` 4 test).
- **Sonuç bildirimleri sessiz:** Komut sonucu bildirimlerini gönderen eski `results` kanalı `IMPORTANCE_DEFAULT` ile oluşturulmuştu ve her sonuçta varsayılan bildirim sesini çalıyordu. Aynı kanal kimliğini yeniden oluşturmak eski sesli ayarları geri getirdiği için sonuçlar artık yeni, sessiz `results_silent` kanalına (`IMPORTANCE_LOW`, `setSound(null, null)`, titreşim yok) düşüyor; eski `results` kanalı siliniyor (`NotifierChannelSpecTest` 3 test).
- **Testler:** 130 birim testi (32 suite), 17 Node prob testi.
- **Cihazda doğrulandı (Redmi Note 10S, MIUI 14 / Android 13):** Dinleme başlarken logcat `TapAgentAudio: bip akışı susturuldu stream=5`, `dumpsys audio` → `STREAM_NOTIFICATION Muted: true` (STREAM_MUSIC etkilenmedi); TTS bipleri ~5 sn'de bir çalınmaya devam etti (`AudioPlayer raw/failure + raw/open`) ama susturulmuş akışa gittiği için duyulmuyor; durdurunca `bip akışı geri açıldı stream=5`, `Muted: false`, ses seviyesi 8'e döndü; dinleme sırasında `am force-stop` sonrası akış susturulmuş kalırken uygulama açılışında `önceki oturumdan kalan susturma geri alındı stream=5` ile geri açıldı.

## Sürüm 0.1.8

- **Joyride tarzı arayüz:** Uygulama içi ekran Joyride'ın (MIT) görsel diliyle yeniden yazıldı: siyah zemin, mürekkep beyazı metin, Joyride mavisi (`#459DFF`); üstte 164dp mavi mikrofon küresi (dokununca dinlemeyi başlatır/durdurur, dinlerken hafifçe nabız atar), beyaz birincil pill **Dinlemeyi Başlat/Durdur** (60dp; mic/stop ikonu) ve `#262626` ikincil pill düğmeler; ayarlar 28dp köşeli koyu kartlarda (Uyandırma, Ajan, Alibaba Token Plan, Komut dene, Özel komutlar). Tema tek koyu palettir (`Theme.Material3.Dark.NoActionBar`); sistem açık/koyu ayarından bağımsız aynı Joyride görünümü.
- **Ajan imleci ("ajan mause") artık görünür:** Eskiden yalnızca dokunma/kaydırma anında beliren küçük bir işaretçi vardı; artık Joyride `SkydivePointer` + `CursorIdle` tasarımından uyarlanan **hayalet imleç** (`AgentCursor`, `CursorIdle`, `drawable-nodpi/cursor.png`) dinleme açıkken ya da komut çalışırken ekranda sürekli görünür (kürenin solu), hafifçe salınır; `tap` hedefe süzülüp nabız atar, `swipe` hedefe süzülür, `type_text` "Yazıyor", `press_key` tuş adı ve hızlı yol eylemleri ("Uygulama açılıyor…" vb.) imlecin yanında etiket gösterir. Hareket azaltma açıksa salınım durur. `TYPE_ACCESSIBILITY_OVERLAY` penceresidir; dokunulamaz, odaklanamaz; ayarlardan **Ajan imlecini göster** ile kapatılabilir.
- **Testler:** `CursorIdleTest` 6 test (salınım zarfı, hareket duraklatma, art arda hareket sürekliliği, sınırlar); `AgentPointerModelTest` (10 test) imleç modeliyle birlikte kaldırıldı; toplam 115 birim testi (29 suite).
- **Cihazda doğrulandı (Redmi Note 10S, MIUI 14 / Android 13):** Joyride tarzı ana ekran + kartlar (normal 440dpi ve 320dp dar ekran) görsel inceleme; dinleme açıkken imleç kürenin solunda görünüyor, durdurunca kayboluyor; erişilebilirlik servisi bağlıyken "Erişilebilirlik ✓".

## Sürüm 0.1.7

- **Dar ekran düzeltmesi:** 320dp genişlikte (küçük ekran / yüksek yazı ölçeği) durum kartındaki **Erişilebilirlik** ve **İzinleri tamamla** düğmeleri yan yana sığmayıp metinleri kırpılıyordu ("Erişilebilirl", "İzinleri"). İki düğme artık tam genişlikte alt alta; düğme metinleri tek satır (maxLines=1), dokunma hedefleri 48dp. v0.1.6'daki diğer her şey aynı.

## Sürüm 0.1.6

- **Ajan işaretçisi ("ajan mause"):** Ekran ajanı dokunduğunda, kaydırdığında, yazdığında ya da tuş bastığında ekranda görsel geri bildirim görünür: dokunmada büyüyüp solan halka, kaydırmada ease-out ilerleyen çizgi, yazma/tuş eylemlerinde kısa rozet ("Yazıyor", "Geri", "Ana ekran", "Son uygulamalar"). İşaretçi `TYPE_ACCESSIBILITY_OVERLAY` penceresinde çizilir; dokunulamaz, odaklanamaz; `reduceMotion` açıksa ölçek büyümez. Ayarlardan **Ajan işaretçisini göster** (varsayılan açık) ile kapatılabilir. `AgentPointerModel` (10 test) saf ve zaman tabanlıdır.
- **Uygulama içi UI/UX yenileme:** Materyal 3 açık/koyu renk token'ları (`values/colors.xml`, `values-night/colors.xml`, `themes.xml`) ile kart düzeni: DURUM (tam genişlik **Dinlemeyi Başlat** + Erişilebilirlik/İzinleri tamamla), UYANDIRMA, ALİBABA TOKEN PLAN (outlined alanlar, API anahtarı kayıtlıyken yardımcı metin), AJAN, KOMUT DENE, SON ÖLÇÜM (monospace), ÖZEL KOMUTLAR (Eylem türü etiketi). Mevcut view ID'leri korundu; 48dp+ dokunma hedefleri; durum metni dinlerken `colorPrimary` ile renklenir.
- **AI backend profesyonelleştirme:** Karar modeline her turda yalnızca en güncel ekran görüntüsü gider (önceki `image_url`'li mesajlar `messages`'tan çıkarılır; bağlam şişmesi biter); `DecisionClient` geçici hata/5xx/429'da kısa bekleme sonrası bir kez yeniden dener; her tur `TapAgent` etiketiyle `tur=… süre=…ms çağrılar=…` olarak loglanır (içerik/anahtar sızmaz); `open_url` de hızlı yola katıldı.
- **Hızlı yol:** Tek araç çağrılı turda `open_app`, `open_url` ya da `answer_call` başarılıysa ikinci model turu ve ekran görüntüsü beklenmez; sonuç doğrudan "<Uygulama> açıldı." / "Bağlantı açıldı." / "Arama cevaplandı." özetiyle döner (`TapAgentFastPathTest` 9 test).
- **Gecikme probu + canlı ölçüm:** Prob realtime soketinde `session.update` el sıkışmasını `RealtimeProtocol.sessionUpdate()` gövdesiyle yapar; canlı Token Plan ölçümü `docs/LATENCY.md` ve sanitize rapor `docs/latency-report-live.json` olarak kayıtlıdır.
- **Cihazda doğrulandı (Redmi Note 10S, MIUI 14 / Android 13):** v0.1.6 güncelleme kurulumu; açık/koyu tema ekran görüntüleri; "Komut dene" ile "google ac" → Google uygulaması açıldı; logcat: `tur=1 süre=1557ms çağrılar=open_app`, `TRACE kaynak=yazılı ilk_token=1518ms karar+eylem=1871ms toplam=1890ms` (çok turlu akışta ~3,1 sn idi).
- Testler: 119 birim testi (29 suite), 17 Node prob testi.

## Sürüm 0.1.5

- **Uyandırma yedeği sağlamlaştırıldı:** Cihaz-içi tanıma hiç "hazır" olamadan üst üste 2 hata verirse (ör. Android System Intelligence/AiAi'de Türkçe Superpacks dil paketi yok: `Failed to get language pack from Superpacks for [tr-TR]`) motor artık sonsuz yeniden deneme döngüsünde kalmıyor; sistem tanımasına (`Settings.Secure.VOICE_RECOGNITION_SERVICE`, ör. Speech Services by Google) düşüyor (`WakeRecognizerPolicy.ON_DEVICE_FAILURE_LIMIT = 2`; `WakeRecognizerPolicyTest` 9 test). Seçilen mod komut sonrası dinlemeye dönüşte korunur; hata kodları `TapAgentWake` etiketiyle loglanır.
- **Cihazda doğrulandı (Redmi Note 10S, MIUI 14 / Android 13):** AiAi'de tr-TR dil paketi olmadığı için motor iki hatadan sonra sistem tanımasına düştü; bildirim "Dinliyor (sistem tanıması): “atlas”" oldu; "atlas" uyandırması + "YouTube'u aç" komutu işlendi (`TRACE kaynak=kısmi ilk_token=1488ms karar+eylem=41611ms toplam=41633ms`; eski YouTube güncelleme ekranı nedeniyle ajan birden çok adım attı, sonucu dürüstçe bildirdi).

## Sürüm 0.1.4

- **Uyandırma düzeltmesi:** manifeste Android 11+ paket görünürlüğü için `<queries><intent><action android:name="android.speech.RecognitionService" /></intent></queries>` eklendi; bu sorgu olmadan Android 12+ cihazlarda `SpeechRecognizer` hiçbir tanıma servisi göremez ve uyandırma hiç başlamazdı. `ManifestRecognitionQueryTest` manifesti doğruluyor.
- **Uyandırma yedeği:** `SpeechWakeEngine` önce cihaz-içi (çevrimdışı) tanımayı kullanır; cihaz-içi tanıma yoksa, oluşturulamazsa ya da Türkçe dil hatası verirse sistem tanımasına düşer (`WakeRecognizerPolicy`, 6 test). Sistem yedeğinde bildirim "Dinliyor (sistem tanıması)" yazar.
- **Gecikme probu:** prob artık `TAPAGENT_REPORT` (varsayılan `latency-report.json`) dosyasına JSON rapor yazıyor; `TAPAGENT_CHAT_MODELS` ile en çok 4 karar modeli ölçülüp karşılaştırılıyor; `karşılaştırma:` satırı realtime commit→olay medyanı + en hızlı chat TTFT medyanını 1000-1400 ms hedefiyle kıyaslıyor (uyanış sonrası alt sınır).
- Testler: 85 birim testi (24 sınıf), 17 Node prob testi.

## Sürüm 0.1.3

- Üçüncü kırmızı takım turu düzeltmeleri (prob): realtime `error` olayı ve `transcription.failed` nedeni düz metin `error` alanında da korunuyor; nesne olmayan JSON çerçeveleri (`null`) yok sayılıyor; `#fragment` içeren realtime URL'si probu düşürmüyor; başarılı ölçümden sonra sunucu close el sıkışmasına cevap vermese bile prob takılmadan 0 koduyla çıkıyor.
- Kotlin: üçüncü kırmızı takım regresyon testleri eklendi (`RealtimeProtocol.buildUrl` sorgu/fragment/kodlama, `DecisionClient` eşzamanlı süre bekçisi + iptal sonrası çağrı + düz metin hata, `ToolExecutor` `type_text` tür doğrulaması).

## Sürüm 0.1.2

- İkinci kırmızı takım turu düzeltmeleri: prob, realtime soketi commit sonrası kapanınca 20 sn beklemeden hata veriyor; realtime URL'si mevcut sorgu parametrelerini ve `#fragment` parçasını koruyor; karar akışına toplam süre sınırı eklendi (yavaş damlayan yanıtlar askıda kalmıyor); düz metin hata zarfları yüzeye çıkıyor; `type_text` dize olmayan ve boş argümanları reddediyor.

## Sürüm 0.1.1

- Dayanıklılık düzeltmeleri: karar akışının iptalde hemen kesilmesi, tek alanlı hata zarflarının yüzeye çıkması, geçersiz koordinatların reddi, JSON kaçışının tüm kontrol karakterlerini kapsaması, probun zaman aşımı ve girdi doğrulaması, komut kaydının iptalde/hata durumunda erken bitmesi ve servis durunca uyandırma bayrağının sıfırlanması.
- v0.1.0 ile aynı özellikler.

## Sürüm 0.1.0

- Sesli uyandırma (sistem tanıması, model gömülü değil), Token Plan realtime komut tanıma, `deepseek-v4.1-flash` karar ve ekran ajanı, özel komutlar, ayarlar, gecikme izi.
- Henüz yok: sesli yanıt (TTS), wake sonrası konuşmayı bölerek canlı transkript, çoklu dil.

## Lisans ve atıf

MIT lisanslı [fundotinc/joyride](https://github.com/fundotinc/joyride) projesinden (OpenAI Skydive'in deneysel Android portu) esinlenilmiş ve mimari yaklaşımından yararlanılmıştır; upstream telif ve MIT lisans metni `LICENSE` dosyasında korunur. OpenAI, ChatGPT, Skydive, Joyride, Alibaba veya Qwen ile bağlantılı değildir; bu adlar ve logolar marka olarak kullanılmaz. Ajan imleci (`cursor.png`, `AgentCursor`, `CursorIdle`) ve arayüz tasarım dili Joyride'dan (MIT) uyarlanmıştır; ayrıntılar `THIRD_PARTY_NOTICES.md` dosyasındadır. Yerel konuşma tanıma için Vosk (`vosk-android`, Apache-2.0) ve Vosk Türkçe küçük model (`vosk-model-small-tr-0.3`, Apache-2.0) kullanılır; JNA bileşeni LGPL-2.1+/Apache-2.0 çift lisanslıdır. Ayrıntılar `THIRD_PARTY_NOTICES.md` dosyasındadır.
