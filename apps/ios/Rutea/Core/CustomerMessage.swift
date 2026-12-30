import Foundation

/// "I'm on my way" for the recipient. Rutea writes it and the driver sends it from WhatsApp or Messages.
enum CustomerMessage {
    enum Moment: Equatable { case arriving(Date), onTheWay, here }

    private static let dialCodes = ["ES": "34", "PT": "351", "FR": "33", "IT": "39", "DE": "49", "AT": "43", "CH": "41", "BE": "32", "NL": "31",
                                    "GB": "44", "IE": "353", "BR": "55", "AD": "376", "US": "1", "CA": "1"]
    /// Countries whose national numbers start with a 0 that is dropped after the country code.
    private static let trunkZero: Set<String> = ["FR", "DE", "AT", "CH", "BE", "NL", "GB", "IE"]

    /// Digits with country code, as WhatsApp wants them; nil when it can't be known.
    static func international(_ phone: String, country: String) -> String? {
        let raw = phone.trimmingCharacters(in: .whitespaces)
        var digits = raw.filter { ("0"..."9").contains($0) }
        guard digits.count >= 6 else { return nil }
        if raw.hasPrefix("+") { return digits }
        if digits.hasPrefix("00") { return String(digits.dropFirst(2)) }
        guard let code = dialCodes[country.uppercased()] else { return nil }
        // "34 600 11 22 33" without the plus: Spanish numbers have nine digits.
        if code == "34", digits.count == 11, digits.hasPrefix("34") { return digits }
        if trunkZero.contains(country.uppercased()), digits.hasPrefix("0") { digits.removeFirst() }
        return code + digits
    }

    /// In the recipient's language, which isn't always the driver's.
    static func text(_ moment: Moment, address: String, country: String, link: String? = nil, appLanguage: String = Bundle.main.preferredLocalizations.first ?? "es") -> String {
        let byCountry = ["ES": "es", "AD": "es", "PT": "pt", "BR": "pt", "FR": "fr", "IT": "it", "DE": "de", "AT": "de", "GB": "en", "IE": "en", "US": "en"]
        let language = byCountry[country.uppercased()] ?? String(appLanguage.prefix(2))
        var time = ""
        if case .arriving(let date) = moment {
            time = date.formatted(Date.FormatStyle(locale: Locale(identifier: language == "en" ? "en_GB" : language)).hour().minute())
        }
        let follow = link.map { ["pt": "\nAcompanhe a sua entrega aqui: \($0)", "fr": "\nSuivez votre livraison ici : \($0)", "it": "\nSegui la consegna qui: \($0)", "de": "\nVerfolgen Sie Ihre Lieferung hier: \($0)",
                                 "en": "\nFollow your delivery here: \($0)"][language] ?? "\nSigue tu entrega aquí: \($0)" } ?? ""
        return sentence(language, moment, time, address) + follow
    }

    private static func sentence(_ language: String, _ moment: Moment, _ time: String, _ address: String) -> String {
        switch (language, moment) {
        case ("pt", .arriving): return "Olá, sou o seu entregador. Chego a \(address) por volta das \(time)."
        case ("pt", .onTheWay): return "Olá, sou o seu entregador. Estou a caminho de \(address)."
        case ("pt", .here): return "Olá, sou o seu entregador. Já cheguei a \(address)."
        case ("fr", .arriving): return "Bonjour, je suis votre livreur. J'arrive vers \(time) à cette adresse : \(address)."
        case ("fr", .onTheWay): return "Bonjour, je suis votre livreur. Je suis en route vers cette adresse : \(address)."
        case ("fr", .here): return "Bonjour, je suis votre livreur. Je suis arrivé à cette adresse : \(address)."
        case ("it", .arriving): return "Buongiorno, sono il corriere. Arrivo verso le \(time) a questo indirizzo: \(address)."
        case ("it", .onTheWay): return "Buongiorno, sono il corriere. Sto arrivando a questo indirizzo: \(address)."
        case ("it", .here): return "Buongiorno, sono il corriere. Sono arrivato a questo indirizzo: \(address)."
        case ("de", .arriving): return "Hallo, hier ist Ihr Paketbote. Ich komme gegen \(time) Uhr zu dieser Adresse: \(address)."
        case ("de", .onTheWay): return "Hallo, hier ist Ihr Paketbote. Ich bin unterwegs zu dieser Adresse: \(address)."
        case ("de", .here): return "Hallo, hier ist Ihr Paketbote. Ich bin jetzt hier: \(address)."
        case ("en", .arriving): return "Hello, this is your delivery driver. I'll be at \(address) around \(time)."
        case ("en", .onTheWay): return "Hello, this is your delivery driver. I'm on my way to \(address)."
        case ("en", .here): return "Hello, this is your delivery driver. I'm at \(address) now."
        case (_, .arriving): return "Hola, soy tu repartidor. Llego a \(address) sobre las \(time)."
        case (_, .onTheWay): return "Hola, soy tu repartidor. Voy de camino a \(address)."
        case (_, .here): return "Hola, soy tu repartidor. Ya estoy en \(address)."
        }
    }

    static func whatsApp(_ phone: String, country: String, text: String) -> URL? {
        international(phone, country: country).flatMap { URL(string: "https://wa.me/\($0)?text=\(encoded(text))") }
    }

    static func sms(_ phone: String, country: String, text: String) -> URL? {
        let number = international(phone, country: country).map { "+\($0)" } ?? phone.filter { ("0"..."9").contains($0) }
        return number.isEmpty ? nil : URL(string: "sms:\(number)&body=\(encoded(text))")
    }

    private static func encoded(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
    }
}
