# Token Plan canlı gecikme ölçümü (27 Aralık 2026)

Bu belge `tools/latency_probe.mjs` ile gerçek Alibaba Cloud **Token Plan** uç noktasına karşı yapılan canlı ölçümün sonucunu kaydeder. Ham (sanitize edilmiş, anahtarsız) rapor: [`docs/latency-report-live.json`](latency-report-live.json).

## Komut

```sh
TAPAGENT_API_KEY="$(cat D:/Joyride/keys/token-plan.key)" \
TAPAGENT_REPORT="D:/Joyride/.atlas/tmp/live-report.json" \
TAPAGENT_SAMPLES=3 \
node tools/latency_probe.mjs
```

API anahtarı çıktıya, rapora ve bu belgeye yazılmadı (`sk-` ve `Bearer` içermediği doğrulandı).

## Ölçüm sonuçları (rapor `createdAt`: 2026-12-27T19:20:35.579Z)

### Karar modeli — `deepseek-v4.1-flash` (chat, akışlı, `enable_thinking=false`, araç `open_app`)

| Örnek | TTFT | Toplam |
|---|---|---|
| 1 | 1179 ms | 1273 ms |
| 2 | 827 ms | 921 ms |
| 3 | 380 ms | 475 ms |
| **Medyan** | **827 ms** | **921 ms** |
| Min / Max | 380 / 1179 ms | 475 / 1273 ms |

### Gerçek zamanlı model — `qwen-audio-3.0-realtime-plus` (realtime ASR)

| Örnek | Bağlantı | Oturum hazır (`session.updated`) | commit → `transcription.completed` | Olay | Metin |
|---|---|---|---|---|---|
| 1 | 198 ms | 494 ms | 678 ms | completed | `""` |
| 2 | 190 ms | 491 ms | 553 ms | completed | `""` |
| **Medyan** | **194 ms** | **493 ms** | **616 ms** | | |

- Prob artık bağlantı açılır açılmaz `session.update` gönderir (uygulamadaki `RealtimeProtocol.sessionUpdate()` ile aynı gövde: `modalities:["text"]`, `input_audio_format:"pcm"`, `turn_detection:null`, Türkçe transkripsiyon talimatı). Bu adım olmadan sunucu `session.updated` göndermiyor ve prob 20 s zaman aşımına düşüyordu.
- Prob, `TAPAGENT_PCM` verilmediği için 700 ms'lik ton PCM üretir; ton konuşma olmadığı için sunucu `completed` olayını boş metinle döndürdü. Gerçek komut metni için `TAPAGENT_PCM=<16 kHz mono s16le konuşma PCM>` verin.

### Uyanış sonrası alt sınır karşılaştırması

```
realtime commit→olay medyanı 616 ms + chat TTFT medyanı 827 ms = 1443 ms
hedef 1000–1400 ms → +43 ms (hedefin 43 ms üstünde)
```

Bu sayı **alt sınırdır**: cihaz-içi uyandırma, komut yakalama/commit gecikmesi, araç yürütme ve uygulamanın ekran görüntüsü turu dahil değildir. Uygulama tarafında tek adımlı `open_app`/`answer_call` turları ikinci model turu ve ekran görüntüsü beklemeden bittiği için (hızlı yol, v0.1.6) gerçek uyanış-sonrası süre bu alt sınırın üzerine yalnızca uyandırma + eylem süresini ekler.

## Yorum ve sınırlar

- Chat TTFT örnekleri arasında belirgin varyans var (380–1179 ms); medyan 827 ms. İlk istek (1179 ms) tipik olarak soğuk bağlantı/TLS gecikmesini içerir.
- Realtime bağlantı (194 ms) + oturum hazır (493 ms) sabit bir kurulum maliyetidir; uygulama uyandırmadan sonra bu bağlantıyı açar ve commit'i izler.
- Hedefin altına inmek için: hazır tutulan sıcak WebSocket bağlantısı, daha kısa komut yakalama eşiği (VAD), veya daha hızlı karar modeli (`TAPAGENT_CHAT_MODELS=deepseek-v4.1-flash,qwen3.8-flash` ile karşılaştırılabilir).
- Önceki 27 Aralık ölçümü ($session.update$ düzeltmesinden önce): chat TTFT 1492/839/484 ms (medyan 839), toplam 1586/933/565 ms (medyan 933); realtime `ERROR: realtime 20 s içinde tamamlanmadı` (el sıkışma düzeltmesiyle çözüldü).
