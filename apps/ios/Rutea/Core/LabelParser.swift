import Foundation

/// On-device reading of Spanish shipping labels ("C/ San Migel 15, 2ºB · 29620 Torremolinos").
/// A lighter port of packages/shared label parsing: enough to work offline and in demo mode;
/// the API (/api/recognition/text) does the full job with geocoder cross-checks.
enum LabelParser {
    private static let streetPrefixes: [(String, String)] = [
        ("c/", "Calle "), ("c.", "Calle "), ("cl.", "Calle "), ("cl ", "Calle "), ("calle", "Calle"),
        ("avda.", "Avenida "), ("avda", "Avenida"), ("av.", "Avenida "), ("avenida", "Avenida"),
        ("pza.", "Plaza "), ("plaza", "Plaza"), ("pº", "Paseo "), ("paseo", "Paseo"),
        ("ctra.", "Carretera "), ("carretera", "Carretera"), ("urb.", "Urbanización "), ("camino", "Camino"),
    ]

    static func parse(_ text: String) -> (fields: ParsedLabel, confidence: Double) {
        let lines = text.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        var f = ParsedLabel(country: "ES")
        var score = 0.0

        // Postal code + city: "29620 Torremolinos (Málaga)"
        if let (cp, city, idx) = postalLine(lines) {
            f.postalCode = cp
            f.city = city
            score += 0.35
            _ = idx
        }

        // Street line
        if let line = lines.first(where: isStreetLine) {
            let (street, number, complement) = splitStreet(line)
            f.street = street
            f.number = number
            f.complement = complement
            score += number != nil ? 0.45 : 0.3
        }

        // Phone
        if let m = text.range(of: #"(\+34\s?)?[6789]\d{2}\s?\d{3}\s?\d{3}"#, options: .regularExpression) {
            f.phone = String(text[m]).replacingOccurrences(of: " ", with: "")
            score += 0.05
        }

        // Recipient: first line that is not a header, street, postal or phone line.
        let skip = ["destinatario", "remitente", "envío", "envio", "pedido", "peso", "ref"]
        if let name = lines.first(where: { l in
            let lower = l.lowercased()
            return !isStreetLine(l) && !l.contains(where: \.isNumber) && !skip.contains(where: lower.hasPrefix) && l.count > 3
        }) {
            f.recipientName = name.capitalized
            score += 0.15
        }
        return (f, min(score, 1))
    }

    static func isStreetLine(_ line: String) -> Bool {
        let lower = line.lowercased()
        return streetPrefixes.contains { lower.hasPrefix($0.0) }
    }

    private static func postalLine(_ lines: [String]) -> (String, String?, Int)? {
        for (i, line) in lines.enumerated() {
            guard let r = line.range(of: #"\b(0[1-9]|[1-4]\d|5[0-2])\d{3}\b"#, options: .regularExpression) else { continue }
            let cp = String(line[r])
            var rest = line[r.upperBound...].trimmingCharacters(in: CharacterSet(charactersIn: " -,·"))
            if let paren = rest.firstIndex(of: "(") { rest = rest[..<paren].trimmingCharacters(in: .whitespaces) }
            return (cp, rest.isEmpty ? nil : rest, i)
        }
        return nil
    }

    static func splitStreet(_ raw: String) -> (String, String?, String?) {
        var line = raw
        let lower = line.lowercased()
        for (prefix, full) in streetPrefixes where lower.hasPrefix(prefix) {
            line = full.trimmingCharacters(in: .whitespaces) + " " + line.dropFirst(prefix.count).trimmingCharacters(in: .whitespaces)
            break
        }
        // "Calle Real 40, 2ºB" → street "Calle Real", number "40", complement "2ºB"
        guard let m = line.range(of: #",?\s*(nº\s*|n\.?\s*)?(\d{1,4}[A-Za-z]?)\b"#, options: .regularExpression) else {
            return (line.trimmingCharacters(in: .whitespaces), nil, nil)
        }
        let street = line[..<m.lowerBound].trimmingCharacters(in: CharacterSet(charactersIn: " ,"))
        let numberPart = line[m].trimmingCharacters(in: CharacterSet(charactersIn: " ,nNº."))
        let complement = line[m.upperBound...].trimmingCharacters(in: CharacterSet(charactersIn: " ,-"))
        return (street, numberPart.isEmpty ? nil : numberPart, complement.isEmpty ? nil : complement)
    }
}
