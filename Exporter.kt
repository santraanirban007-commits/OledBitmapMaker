package com.oledbitmap.maker

import java.util.Locale

object Exporter {

    enum class Format(val label: String, val ext: String) {
        ADAFRUIT("Arduino · Adafruit SSD1306 (drawBitmap)", "h"),
        U8G2("Arduino · U8g2 (drawXBM)", "h"),
        PAGES("Arduino · raw SSD1306 pages (vertical bytes)", "h"),
        MICROPYTHON("MicroPython · framebuf MONO_VLSB", "py")
    }

    fun sanitize(n: String): String {
        var r = n.trim().replace(Regex("[^A-Za-z0-9_]"), "_")
        if (r.isEmpty()) r = "myBitmap"
        if (r[0].isDigit()) r = "_$r"
        return r
    }

    fun bytes(m: MonoBitmap, f: Format): ByteArray = when (f) {
        Format.ADAFRUIT -> horizontal(m, true)
        Format.U8G2 -> horizontal(m, false)
        Format.PAGES, Format.MICROPYTHON -> vertical(m)
    }

    /** Row by row. Each row padded to a whole byte. msbFirst = Adafruit_GFX, !msbFirst = XBM/U8g2. */
    private fun horizontal(m: MonoBitmap, msbFirst: Boolean): ByteArray {
        val bpr = (m.w + 7) / 8
        val out = ByteArray(bpr * m.h)
        for (y in 0 until m.h) for (bx in 0 until bpr) {
            var b = 0
            for (bit in 0 until 8) {
                val x = bx * 8 + bit
                if (m.get(x, y)) b = b or (if (msbFirst) (0x80 shr bit) else (1 shl bit))
            }
            out[y * bpr + bx] = b.toByte()
        }
        return out
    }

    /** SSD1306 page layout: one byte = 8 vertical pixels, LSB on top, page after page. */
    private fun vertical(m: MonoBitmap): ByteArray {
        val pages = (m.h + 7) / 8
        val out = ByteArray(pages * m.w)
        for (p in 0 until pages) for (x in 0 until m.w) {
            var b = 0
            for (i in 0 until 8) if (m.get(x, p * 8 + i)) b = b or (1 shl i)
            out[p * m.w + x] = b.toByte()
        }
        return out
    }

    private fun hex(v: Byte): String = String.format(Locale.US, "0x%02X", v.toInt() and 0xFF)

    private fun hexLines(data: ByteArray, indent: String): String {
        val sb = StringBuilder()
        for (i in data.indices) {
            if (i % 16 == 0) sb.append(indent)
            sb.append(hex(data[i]))
            if (i != data.size - 1) sb.append(',')
            if (i % 16 == 15 || i == data.size - 1) sb.append('\n') else sb.append(' ')
        }
        return sb.toString()
    }

    fun code(m: MonoBitmap, f: Format, name: String, sketch: Boolean): String {
        val data = bytes(m, f)
        val w = m.w
        val h = m.h
        val sb = StringBuilder()

        when (f) {
            Format.ADAFRUIT -> {
                if (sketch) {
                    sb.append("#include <Wire.h>\n#include <Adafruit_GFX.h>\n#include <Adafruit_SSD1306.h>\n\n")
                    sb.append("#define SCREEN_WIDTH $w\n#define SCREEN_HEIGHT $h\n")
                    sb.append("Adafruit_SSD1306 display(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, -1);\n\n")
                }
                sb.append("// '$name', ${w}x${h}px, ${data.size} bytes\n")
                sb.append("const unsigned char $name[] PROGMEM = {\n")
                sb.append(hexLines(data, "  "))
                sb.append("};\n")
                if (sketch) {
                    sb.append("\nvoid setup() {\n")
                    sb.append("  Serial.begin(115200);\n")
                    sb.append("  if (!display.begin(SSD1306_SWITCHCAPVCC, 0x3C)) {\n")
                    sb.append("    Serial.println(F(\"SSD1306 init failed\"));\n")
                    sb.append("    for (;;);\n")
                    sb.append("  }\n")
                    sb.append("  display.clearDisplay();\n")
                    sb.append("  display.drawBitmap(0, 0, $name, $w, $h, SSD1306_WHITE);\n")
                    sb.append("  display.display();\n")
                    sb.append("}\n\nvoid loop() {}\n")
                } else {
                    sb.append("// Use: display.drawBitmap(0, 0, $name, $w, $h, SSD1306_WHITE);\n")
                }
            }

            Format.U8G2 -> {
                if (sketch) {
                    sb.append("#include <Arduino.h>\n#include <U8g2lib.h>\n#include <Wire.h>\n\n")
                    if (h == 32) {
                        sb.append("U8G2_SSD1306_128X32_UNIVISION_F_HW_I2C u8g2(U8G2_R0, U8X8_PIN_NONE);\n\n")
                    } else {
                        sb.append("// Change this constructor to match your display\n")
                        sb.append("U8G2_SSD1306_128X64_NONAME_F_HW_I2C u8g2(U8G2_R0, U8X8_PIN_NONE);\n\n")
                    }
                }
                sb.append("#define ${name}_width $w\n#define ${name}_height $h\n")
                sb.append("static const unsigned char $name[] U8X8_PROGMEM = {\n")
                sb.append(hexLines(data, "  "))
                sb.append("};\n")
                if (sketch) {
                    sb.append("\nvoid setup() {\n")
                    sb.append("  u8g2.begin();\n")
                    sb.append("  u8g2.clearBuffer();\n")
                    sb.append("  u8g2.drawXBM(0, 0, $w, $h, $name);\n")
                    sb.append("  u8g2.sendBuffer();\n")
                    sb.append("}\n\nvoid loop() {}\n")
                } else {
                    sb.append("// Use: u8g2.drawXBM(0, 0, $w, $h, $name);\n")
                }
            }

            Format.PAGES -> {
                val pages = (h + 7) / 8
                if (sketch) sb.append("#include <Wire.h>\n\n#define OLED_ADDR 0x3C\n\n")
                sb.append("// '$name', ${w}x${h}px, ${data.size} bytes\n")
                sb.append("// 1 byte = 8 vertical pixels (LSB = top), $pages pages x $w columns\n")
                sb.append("const uint8_t $name[] PROGMEM = {\n")
                sb.append(hexLines(data, "  "))
                sb.append("};\n")
                if (sketch) {
                    val com = if (h == 64) "0x12" else "0x02"
                    sb.append("\nvoid cmd(uint8_t c) {\n")
                    sb.append("  Wire.beginTransmission(OLED_ADDR);\n  Wire.write(0x00);\n  Wire.write(c);\n  Wire.endTransmission();\n}\n\n")
                    sb.append("void setup() {\n  Wire.begin();\n")
                    sb.append("  static const uint8_t initSeq[] = {\n")
                    sb.append("    0xAE, 0xD5, 0x80, 0xA8, ${hex((h - 1).toByte())}, 0xD3, 0x00, 0x40,\n")
                    sb.append("    0x8D, 0x14, 0x20, 0x00, 0xA1, 0xC8, 0xDA, $com,\n")
                    sb.append("    0x81, 0xCF, 0xD9, 0xF1, 0xDB, 0x40, 0xA4, 0xA6, 0xAF\n  };\n")
                    sb.append("  for (uint8_t i = 0; i < sizeof(initSeq); i++) cmd(initSeq[i]);\n")
                    sb.append("  cmd(0x21); cmd(0); cmd(${w - 1});\n")
                    sb.append("  cmd(0x22); cmd(0); cmd(${pages - 1});\n")
                    sb.append("  for (uint16_t i = 0; i < sizeof($name); i += 16) {\n")
                    sb.append("    Wire.beginTransmission(OLED_ADDR);\n    Wire.write(0x40);\n")
                    sb.append("    for (uint8_t j = 0; j < 16 && (i + j) < sizeof($name); j++)\n")
                    sb.append("      Wire.write(pgm_read_byte(&$name[i + j]));\n")
                    sb.append("    Wire.endTransmission();\n  }\n}\n\nvoid loop() {}\n")
                }
            }

            Format.MICROPYTHON -> {
                if (sketch) {
                    sb.append("from machine import Pin, I2C\nimport ssd1306, framebuf\n\n")
                    sb.append("W, H = $w, $h\n")
                    sb.append("i2c = I2C(0, scl=Pin(22), sda=Pin(21))  # change pins for your board\n")
                    sb.append("oled = ssd1306.SSD1306_I2C(W, H, i2c)\n\n")
                } else {
                    sb.append("import framebuf\n\n")
                }
                sb.append("# '$name', ${w}x${h}px, ${data.size} bytes\n")
                sb.append("$name = bytearray([\n")
                sb.append(hexLines(data, "    "))
                sb.append("])\n")
                sb.append("fb = framebuf.FrameBuffer($name, $w, $h, framebuf.MONO_VLSB)\n")
                if (sketch) {
                    sb.append("oled.fill(0)\noled.blit(fb, 0, 0)\noled.show()\n")
                }
            }
        }
        return sb.toString()
    }
}
