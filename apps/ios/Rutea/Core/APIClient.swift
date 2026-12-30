import Foundation
import Security

struct APIError: LocalizedError, Equatable {
    var code: String
    var message: String?
    var errorDescription: String? { APIError.messages[code] ?? message ?? String(localized: "Algo ha fallado. Inténtalo de nuevo.") }

    static let offline = APIError(code: "OFFLINE")
    static let messages: [String: String] = [
        "VALIDATION": String(localized: "Hay campos que no son correctos. Revísalos e inténtalo de nuevo."),
        "UNAUTHENTICATED": String(localized: "Tu sesión ha caducado. Vuelve a entrar."),
        "INVALID_CREDENTIALS": String(localized: "Correo o contraseña incorrectos."),
        "EMAIL_TAKEN": String(localized: "No se ha podido crear la cuenta con ese correo."),
        "RATE_LIMITED": String(localized: "Demasiados intentos. Espera un momento."),
        "ADDRESS_NOT_FOUND": String(localized: "No hemos encontrado esa dirección. Revisa la calle, el número y el código postal."),
        "ADDRESS_AMBIGUOUS": String(localized: "Hay varias direcciones posibles. Elige la correcta."),
        "PROVIDER_UNAVAILABLE": String(localized: "El servicio de mapas no responde. Inténtalo en unos minutos."),
        "ROUTE_TOO_LARGE": String(localized: "La ruta tiene demasiadas paradas."),
        "NO_DELIVERIES": String(localized: "Añade al menos una entrega."),
        "ROUTE_NOT_EDITABLE": String(localized: "Esta ruta ya no se puede editar."),
        "OCR_FAILED": String(localized: "No hemos podido leer la etiqueta. Prueba con más luz o escribe la dirección."),
        "OFFLINE": String(localized: "Sin conexión. Lo guardamos y lo enviamos cuando vuelva la red."),
        "PLAN_LIMIT": String(localized: "Has llegado al límite del plan gratuito."),
        // The server's own texts for these are in Portuguese, for the web app.
        "CONFLICT": String(localized: "Esto ha cambiado mientras tanto. Vuelve a abrirlo e inténtalo de nuevo."),
        "FORBIDDEN": String(localized: "No tienes permiso para hacer esto."),
        "NOT_FOUND": String(localized: "Ya no existe o ya no tienes acceso."),
        "INVITE_NOT_FOUND": String(localized: "Este código no existe, ya se ha usado o ha caducado."),
        "COMPANY_PLAN_REQUIRED": String(localized: "La empresa no tiene un plan activo. El dueño puede elegirlo en Ajustes > Empresa."),
        "COMPANY_PLAN_FULL": String(localized: "La empresa ya tiene todos los repartidores de su plan."),
        "COMPANY_NO_PLACE": String(localized: "Ahora mismo no hay sitio en esta empresa. Avisa a quien te dio el código: puedes volver a usarlo."),
        "ALREADY_MEMBER": String(localized: "Ya formas parte de esta empresa."),
        "IMPORT_UNREADABLE": String(localized: "No hemos podido leer este archivo. Guarda la hoja como .xlsx o .csv."),
        "IMPORT_NO_ADDRESS": String(localized: "No encontramos direcciones. La hoja necesita una fila con los títulos de las columnas, y una llamada «Dirección»."),
        "IMPORT_TOO_LONG": String(localized: "La hoja tiene más de 150 entregas. Divídela en dos."),
        "LOCATION_UNAVAILABLE": String(localized: "No sabemos dónde estás. Activa la ubicación o elige una dirección de salida."),
    ]
}

/// Talks to the Rutea API (apps/api). Native clients send `X-Derepart-Client: native` and the
/// Supabase access token as Bearer, so no cookies are involved.
final class APIClient {
    static let shared = APIClient()

    var baseURL: URL { AppConfig.apiURL }

    private let decoder = JSONDecoder()
    private let encoder = JSONEncoder()

    func get<T: Decodable>(_ path: String) async throws -> T { try await send("GET", path, body: Optional<Int>.none) }
    func get<T: Decodable>(_ path: String, query: [String: String]) async throws -> T { try await send("GET", path, query: query, body: Optional<Int>.none) }
    func post<T: Decodable, B: Encodable>(_ path: String, _ body: B) async throws -> T { try await send("POST", path, body: body) }
    func put<T: Decodable, B: Encodable>(_ path: String, _ body: B) async throws -> T { try await send("PUT", path, body: body) }
    func patch<T: Decodable, B: Encodable>(_ path: String, _ body: B) async throws -> T { try await send("PATCH", path, body: body) }
    func delete(_ path: String) async throws { let _: Empty = try await send("DELETE", path, body: Optional<Int>.none) }
    func deleteReturning<T: Decodable>(_ path: String) async throws -> T { try await send("DELETE", path, body: Optional<Int>.none) }

    /// The body as it comes, for images.
    func data(_ path: String) async throws -> Data { try await raw("GET", path, body: Optional<Int>.none) }

    struct Empty: Decodable {}
    private struct ErrorWrapper: Decodable { struct E: Decodable { var code: String; var message: String? }; var error: E }

    private func send<T: Decodable, B: Encodable>(_ method: String, _ path: String, query: [String: String] = [:], body: B?) async throws -> T {
        let data = try await raw(method, path, query: query, body: body)
        if T.self == Empty.self || data.isEmpty { return try decoder.decode(T.self, from: Data("{}".utf8)) }
        return try decoder.decode(T.self, from: data)
    }

    private func raw<B: Encodable>(_ method: String, _ path: String, query: [String: String] = [:], body: B?, retried: Bool = false) async throws -> Data {
        let token = SupabaseAuth.shared.isSignedIn ? try await SupabaseAuth.shared.accessToken() : nil
        var url = baseURL.appendingPathComponent(path)
        if !query.isEmpty { url.append(queryItems: query.map { URLQueryItem(name: $0.key, value: $0.value) }) }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 30
        req.setValue("native", forHTTPHeaderField: "X-Derepart-Client")
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try encoder.encode(body)
        }
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await URLSession.shared.data(for: req)
        } catch let err as URLError where [.notConnectedToInternet, .networkConnectionLost, .cannotConnectToHost, .timedOut].contains(err.code) {
            throw APIError.offline
        }
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        if status == 401 && token != nil && !retried {
            // The token may have been revoked or expired early: refresh once and retry.
            try await SupabaseAuth.shared.refresh()
            return try await raw(method, path, query: query, body: body, retried: true)
        }
        guard (200..<300).contains(status) else {
            if let w = try? decoder.decode(ErrorWrapper.self, from: data) { throw APIError(code: w.error.code, message: w.error.message) }
            throw APIError(code: status == 401 ? "UNAUTHENTICATED" : "INTERNAL")
        }
        return data
    }
}

/// Minimal Keychain wrapper. Items are readable after first unlock and never leave this device.
enum Keychain {
    private static let service = "app.rutea.ios"

    static func save(_ value: String, for key: String) {
        delete(key)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData as String: Data(value.utf8),
        ]
        SecItemAdd(query as CFDictionary, nil)
    }

    static func read(_ key: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func delete(_ key: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
        SecItemDelete(query as CFDictionary)
    }
}
