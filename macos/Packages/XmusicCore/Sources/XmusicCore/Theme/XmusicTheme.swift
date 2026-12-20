import Foundation

public struct RGBColor: Equatable, Hashable, Sendable {
    public let r: Double // 0...1
    public let g: Double // 0...1
    public let b: Double // 0...1
    public let a: Double // 0...1

    public init(r: Double, g: Double, b: Double, a: Double = 1.0) {
        self.r = min(max(r, 0), 1)
        self.g = min(max(g, 0), 1)
        self.b = min(max(b, 0), 1)
        self.a = min(max(a, 0), 1)
    }

    public init(redByte: Int, greenByte: Int, blueByte: Int, alpha: Double = 1.0) {
        self.init(
            r: Double(min(max(redByte, 0), 255)) / 255.0,
            g: Double(min(max(greenByte, 0), 255)) / 255.0,
            b: Double(min(max(blueByte, 0), 255)) / 255.0,
            a: alpha
        )
    }

    public var hexRGB: String {
        String(
            format: "#%02X%02X%02X",
            Int((r * 255.0).rounded()),
            Int((g * 255.0).rounded()),
            Int((b * 255.0).rounded())
        )
    }
}

public struct XmusicThemeSeedOption: Identifiable, Equatable, Sendable {
    public let id: String
    public let color: RGBColor
    public let hex: String

    public init(id: String, color: RGBColor, hex: String) {
        self.id = id
        self.color = color
        self.hex = hex
    }
}

/// 6 cross-platform theme seeds matching Android `XmusicThemeSeed.kt`.
public enum XmusicThemeSeeds {
    public static let defaultSeedId = "xmusic"
    public static let androidDynamicSeedId = "dynamic"
    public static let defaultSeedColor = RGBColor(redByte: 77, greenByte: 175, blueByte: 124)

    public static let options: [XmusicThemeSeedOption] = [
        XmusicThemeSeedOption(id: "xmusic", color: RGBColor(redByte: 77, greenByte: 175, blueByte: 124), hex: "#4DAF7C"),
        XmusicThemeSeedOption(id: "ocean", color: RGBColor(redByte: 59, greenByte: 130, blueByte: 206), hex: "#3B82CE"),
        XmusicThemeSeedOption(id: "iris", color: RGBColor(redByte: 124, greenByte: 92, blueByte: 204), hex: "#7C5CCC"),
        XmusicThemeSeedOption(id: "coral", color: RGBColor(redByte: 218, greenByte: 92, blueByte: 114), hex: "#DA5C72"),
        XmusicThemeSeedOption(id: "amber", color: RGBColor(redByte: 212, greenByte: 132, blueByte: 42), hex: "#D4842A"),
        XmusicThemeSeedOption(id: "slate", color: RGBColor(redByte: 92, greenByte: 118, blueByte: 130), hex: "#5C7682"),
    ]

    public static func find(id: String?) -> XmusicThemeSeedOption {
        options.first(where: { $0.id == id }) ?? options[0]
    }
}

/// Platform-independent surface & accent tokens matching `macos/DESIGN.md`.
/// Dark mode strictly avoids pure `#000000` backgrounds and pure `#FFFFFF` text.
public struct XmusicMacPalette: Equatable, Sendable {
    public let isDark: Bool
    public let accent: RGBColor
    public let canvasBackground: RGBColor
    public let elevatedSurface: RGBColor
    public let textPrimary: RGBColor
    public let textSecondary: RGBColor
    public let hairlineBorder: RGBColor
    public let heartColor: RGBColor
    public let errorColor: RGBColor
    public let onlineColor: RGBColor
}

public enum XmusicColorEngine {
    public static func parseColor(_ colorStr: String?, fallback: RGBColor = XmusicThemeSeeds.defaultSeedColor) -> RGBColor {
        guard let trimmed = colorStr?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return fallback
        }
        if trimmed.hasPrefix("#") {
            let hex = String(trimmed.dropFirst())
            if hex.count == 3 || hex.count == 4 {
                let chars = Array(hex)
                guard let r = Int(String([chars[0], chars[0]]), radix: 16),
                      let g = Int(String([chars[1], chars[1]]), radix: 16),
                      let b = Int(String([chars[2], chars[2]]), radix: 16) else {
                    return fallback
                }
                return RGBColor(redByte: r, greenByte: g, blueByte: b)
            }
            if hex.count == 6 || hex.count == 8 {
                let chars = Array(hex)
                guard let r = Int(String(chars[0...1]), radix: 16),
                      let g = Int(String(chars[2...3]), radix: 16),
                      let b = Int(String(chars[4...5]), radix: 16) else {
                    return fallback
                }
                return RGBColor(redByte: r, greenByte: g, blueByte: b)
            }
            return fallback
        }

        let pattern = #"rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)"#
        if let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]),
           let match = regex.firstMatch(in: trimmed, range: NSRange(trimmed.startIndex..., in: trimmed)),
           let rRange = Range(match.range(at: 1), in: trimmed),
           let gRange = Range(match.range(at: 2), in: trimmed),
           let bRange = Range(match.range(at: 3), in: trimmed) {
            let r = Int((Double(trimmed[rRange]) ?? 77).rounded())
            let g = Int((Double(trimmed[gRange]) ?? 175).rounded())
            let b = Int((Double(trimmed[bRange]) ?? 124).rounded())
            return RGBColor(redByte: r, greenByte: g, blueByte: b)
        }
        return fallback
    }

    public static func relativeLuminance(_ c: RGBColor) -> Double {
        func linearize(_ v: Double) -> Double {
            v <= 0.03928 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linearize(c.r) + 0.7152 * linearize(c.g) + 0.0722 * linearize(c.b)
    }

    public static func buildMacPalette(seed: RGBColor, isDark: Bool) -> XmusicMacPalette {
        if isDark {
            return XmusicMacPalette(
                isDark: true,
                accent: seed,
                canvasBackground: RGBColor(redByte: 0x15, greenByte: 0x16, blueByte: 0x17), // #151617
                elevatedSurface: RGBColor(redByte: 0x1E, greenByte: 0x20, blueByte: 0x22),  // #1E2022
                textPrimary: RGBColor(redByte: 0xE5, greenByte: 0xE7, blueByte: 0xEB),      // #E5E7EB
                textSecondary: RGBColor(redByte: 0x9A, greenByte: 0xA1, blueByte: 0xAA),    // #9AA1AA
                hairlineBorder: RGBColor(r: 1, g: 1, b: 1, a: 0.08),
                heartColor: RGBColor(redByte: 0xFF, greenByte: 0x5A, blueByte: 0x60),       // #FF5A60
                errorColor: RGBColor(redByte: 0xFF, greenByte: 0x69, blueByte: 0x61),       // #FF6961
                onlineColor: RGBColor(redByte: 0x30, greenByte: 0xA4, blueByte: 0x6C)       // #30A46C
            )
        }
        return XmusicMacPalette(
            isDark: false,
            accent: seed,
            canvasBackground: RGBColor(redByte: 0xFA, greenByte: 0xFA, blueByte: 0xFA),     // #FAFAFA
            elevatedSurface: RGBColor(redByte: 0xFF, greenByte: 0xFF, blueByte: 0xFF),      // #FFFFFF
            textPrimary: RGBColor(redByte: 0x1C, greenByte: 0x1D, blueByte: 0x1F),          // #1C1D1F
            textSecondary: RGBColor(redByte: 0x63, greenByte: 0x68, blueByte: 0x70),        // #636870
            hairlineBorder: RGBColor(r: 0, g: 0, b: 0, a: 0.08),
            heartColor: RGBColor(redByte: 0xE5, greenByte: 0x48, blueByte: 0x4D),           // #E5484D
            errorColor: RGBColor(redByte: 0xD9, greenByte: 0x38, blueByte: 0x3A),           // #D9383A
            onlineColor: RGBColor(redByte: 0x30, greenByte: 0xA4, blueByte: 0x6C)           // #30A46C
        )
    }
}
