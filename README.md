# OLED Bitmap Maker (Android)

Je kono bhasha-r text (Bangla, Hindi, English, Tamil, Arabic, Japanese ... sob) ke
0.96" OLED (128x64 SSD1306) er jonno bitmap / C array e convert kore.

## Build korar niyom
1. Android Studio (Ladybug ba notun) install korun.
2. `File > Open` e ei `OledBitmapMaker` folder select korun, Gradle sync hote din.
3. Phone USB-te connect kore (USB debugging on) Run likhe ▶ press korun.
   APK chaile: `Build > Build Bundle(s) / APK(s) > Build APK(s)`.

## Feature list
- Text input: je kono bhasha, multi-line, 19 ta sample bhasha (ek tap-e insert)
- Font: 10+ system font, assets/fonts folder-er font, ar "Import font" diye .ttf/.otf add
  (Font-e glyph na thakle Android nijer Noto font diye fill kore, tai Bangla/Hindi sob-e kaj kore)
- Size, Bold, Italic, Letter spacing, Line spacing, Auto-fit (screen-e fit kore dey)
- Display preset: 128x64, 128x32, 64x48, 72x40, 96x16, 128x128, 256x64 ar Custom size
- Align (left/center/right + top/middle/bottom), Offset X/Y
- Image/logo import (Floyd-Steinberg dither shoho)
- Threshold, Anti-alias, Invert, Border, Rotate 0/90/180/270, Flip H/V
- Live OLED preview: White / Blue / Yellow / Green / Yellow+Blue (0.96" er moto) + pixel grid
- Pixel editor: angul diye pixel draw/erase kore final touch-up
- Export format: Adafruit SSD1306, U8g2 (XBM), raw SSD1306 pages, MicroPython framebuf
- Optional full example sketch, Copy, Share, Save .h/.py, Save .bin, Save PNG preview
- Sob setting app bondho korleo save thake

## Arduino-te use
Adafruit format e generate kore `Include full example sketch` tick korle puro .ino code pabe.
Library lagbe: Adafruit GFX + Adafruit SSD1306 (Library Manager theke).

## Notes
- Preview/tonal: 1 pixel = 1 OLED pixel. Chhoto size e Bangla juktakkhor sposhto korte
  size 14-16px+ ar Anti-alias on rekhe Threshold ektu komiye (100-120) dekhun.
- Bhalo Bangla font chaile `app/src/main/assets/fonts/` e Noto Sans Bengali / Hind Siliguri .ttf rakhun.
