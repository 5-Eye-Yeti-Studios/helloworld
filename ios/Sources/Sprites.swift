import SwiftUI

/// The little pixel icons from the Android app, drawn from the same rows of characters: each letter a
/// colour from the shared palette, "." empty, with a one-pixel outline around the shape.
struct PixelSprite: View {
    let rows: [String]
    var colors: [Character: UInt32] = [:]
    var outline: UInt32? = 0xFF3D2414

    static let keys: [Character: UInt32] = [
        "O": 0xFFE8742C, "o": 0xFFF4A259, "r": 0xFFB8521B, "A": 0xFF3FB8AF, "a": 0xFF8FD9D1, "q": 0xFF22706B,
        "W": 0xFFF7EFDC, "w": 0xFFECDCB9, "b": 0xFFA8774C, "B": 0xFF7A4A2A, "D": 0xFF3D2414,
        "g": 0xFFA9CF6A, "G": 0xFF6FA84A, "h": 0xFFD9A03A,
    ]
    static func color(_ v: UInt32) -> Color {
        Color(red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255, blue: Double(v & 0xFF) / 255)
    }

    var body: some View {
        Canvas { ctx, size in
            let grid = rows.map { Array($0) }
            let o = outline != nil ? 1 : 0
            let h = grid.count + 2 * o, w = (grid.map { $0.count }.max() ?? 0) + 2 * o
            let px = min(size.width / CGFloat(w), size.height / CGFloat(h)).rounded(.down) > 0 ? min(size.width / CGFloat(w), size.height / CGFloat(h)).rounded(.down) : min(size.width / CGFloat(w), size.height / CGFloat(h))
            let x0 = (size.width - px * CGFloat(w)) / 2, y0 = (size.height - px * CGFloat(h)) / 2
            func filled(_ x: Int, _ y: Int) -> Character? {
                let ry = y - o, rx = x - o
                guard ry >= 0, ry < grid.count, rx >= 0, rx < grid[ry].count else { return nil }
                let c = grid[ry][rx]; return (c == "." || c == " ") ? nil : c
            }
            for y in 0..<h { for x in 0..<w {
                var col: UInt32?
                if let c = filled(x, y) { col = colors[c] ?? PixelSprite.keys[c] ?? 0xFF3D2414 }
                else if let ol = outline, filled(x - 1, y) != nil || filled(x + 1, y) != nil || filled(x, y - 1) != nil || filled(x, y + 1) != nil { col = ol }
                if let col { ctx.fill(Path(CGRect(x: x0 + CGFloat(x) * px, y: y0 + CGFloat(y) * px, width: px, height: px)), with: .color(PixelSprite.color(col))) }
            } }
        }
    }
}

/// A block's icon on the rail (the same as Android's): Hollows is a little ghost.
struct BlockIcon: View {
    let id: String
    var body: some View {
        switch id {
        case "hollows": PixelSprite(rows: ["...WWWW...", "..WWWWWW..", ".WWWWWWWW.", ".WDDWWDDW.", ".WDDWWDDW.", ".WWWWWWWW.", ".WWWmmWWW.", ".WWWmmWWW.", ".WWWWWWWW.", ".WW.WW.WW.", ".W..W..W.."], colors: ["m": 0xFF5A3A5A], outline: 0xFF22706B)
        case "gusts": PixelSprite(rows: ["...WWW....", "..WWWWW.W.", ".WWWWWWWWW", "WWWWWWWWWW", "aaaaaaaaaa"], outline: 0xFF22706B)
        case "reflections": PixelSprite(rows: ["....b.....", "....b.....", "BBBBBBBBBB", ".BrrrrrrB.", "..BBBBBB..", "aaaaaaaaaa"], colors: ["r": 0xFF5A3A22])
        case "leaves": PixelSprite(rows: ["..GGGG..", ".GgGGGG.", "GgGGGGGG", "GGGGGGqG", ".GGGGqG.", "...BB...", "...BB..."], colors: ["q": 0xFF3F7A3A])
        case "minds": PixelSprite(rows: ["..rrrr....", ".rOOOOr...", "rOOOOOOr..", "..WW..rr..", "..WW.rOOr.", "..WW..WW..", ".WWWW.WW.."], colors: ["r": 0xFFB8521B])
        case "bumble": PixelSprite(rows: [".DDDDDDDD.", "DwwwwwwwwD", ".hhhhhhhh.", ".hhhhhhhh.", ".hDDDDDDh.", ".rrrrrrrr.", ".hhhhhhhh.", ".hhh..hhh.", ".BB....BB."], colors: ["h": 0xFFE2B455, "r": 0xFFB8822A])
        case "pickup": PixelSprite(rows: ["....OOOO....", "....OaaO....", "OOOOOaaOOOO.", "OOOOOOOOOOOw", "rrrrrrrrrrrr", ".DD.....DD..", ".DD.....DD.."], colors: ["a": 0xFF8FD9D1])
        default: PixelSprite(rows: ["..o.o..", ".oOoOo.", "oOOWOOo", ".oOoOo.", "..oGo..", "...G...", "..GG..."])
        }
    }
}
