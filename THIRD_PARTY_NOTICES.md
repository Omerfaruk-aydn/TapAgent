# Üçüncü taraf bildirimleri

TapAgent aşağıdaki açık kaynak projeden uyarlanmış kod ve görsel varlık içerir.

## Joyride — fundotinc/joyride

- Kaynak: https://github.com/fundotinc/joyride (0.1.27, commit a4afc71)
- Lisans: MIT (tam metin aşağıda)
- Telif: Copyright (c) 2026 Thomas Dimson and contributors

Uyarlanan öğeler:

- `app/src/main/res/drawable-nodpi/cursor.png`: Joyride imleç görseli.
- `app/src/main/java/app/tapagent/overlay/CursorIdle.kt`: Joyride `CursorIdle` salınım tasarımının Kotlin uyarlaması.
- `app/src/main/java/app/tapagent/overlay/AgentCursor.kt`: Joyride `SkydivePointer` + `SkydiveOverlays` (imleç, nabız, basma, etiket; TYPE_ACCESSIBILITY_OVERLAY katmanı) tasarımının uyarlaması.
- `app/src/main/res/values/colors.xml`, `themes.xml`, `layout/activity_main.xml`, `layout/item_custom_command.xml`, `drawable/ta_orb.xml`: Joyride görsel dili (siyah zemin, #459DFF mavisi, #E6E6E6/#A1A1A6 metin, beyaz/#262626 pill düğmeler, mavi küre) örnek alınarak hazırlandı.

Not: Joyride'ın `art/SetupViews.kt` gibi bazı dosyaları nOS'tan (Fun Limited Liability Company, Apache-2.0) uyarlamadır. TapAgent bu dosyaların kodunu kopyalamamış; yalnızca yukarıdaki öğeleri MIT lisanslı Joyride kaynaklarından (imleç ve tasarım token'ları) uyarlamıştır.

## Joyride MIT lisansı

```
MIT License

Copyright (c) 2026 Thomas Dimson and contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
