import Foundation
import Security

struct APIError: LocalizedError, Equatable {
    var code: String
    var message: String?
    var errorDescription: String? { APIError.messages[code] ?? message ?? "Algo ha fallado. Inténtalo de nuevo." }

    static let offline = APIError(code: "OFFLINE")
    static let messages: [String: String] = [
        "VALIDATION": "Hay campos que no son correctos. Revísalos e inténtalo de nuevo.",
        "UNAUTHENTICATED": "Tu sesión ha caducado. Vuelve a entrar.",
        "INVALID_CREDENTIALS": "Correo o contraseña incorrectos.",
        "EMAIL_TAKEN": "No se ha podido crear la cuenta con ese correo.",
        "RATE_LIMITED": "Demasiados intentos. Espera un momento.",
        "ADDRESS_NOT_FOUND": "No hemos encontrado esa dirección. Revisa la calle, el número y el código postal.",
        "ADDRESS_AMBIGUOUS": "Hay varias direcciones posibles. Elige la correcta.",
        "PROVIDER_UNAVAILABLE": "El servicio de mapas no responde. Inténtalo en unos minutos.",
        "ROUTE_TOO_LARGE": "La ruta tiene demasiadas paradas.",
        "NO_DELIVERIES": "Añade al menos una entrega.",
        "ROUTE_NOT_EDITABLE": "Esta ruta ya no se puede editar.",
        "OCR_FAILED": "No hemos podido leer la etiqueta. Prueba con más luz o escribe la dirección.",
        "OFFLINE": "Sin conexión. Lo guardamos y lo enviamos cuando vuelva la red.",
        "PLAN_LIMIT": "Has llegado al límite del plan gratuito.",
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
    func post<T: Decodable, B: Encodable>(_ path: String, _ body: B) async throws -> T { try await send("POST", path, body: body) }
    func put<T: Decodable, B: Encodable>(_ path: String, _ body: B) async throws -> T { try await send("PUT", path, body: body) }
    func patch<T: Decodable, B: Encodable>(_ path: String, _ body: B) async throws -> T { try await send("PATCH", path, body: body) }
    func delete(_ path: String) async throws { let _: Empty = try await send("DELETE", path, body: Optional<Int>.none) }
    func deleteReturning<T: Decodable>(_ path: String) async throws -> T { try await send("DELETE", path, body: Optional<Int>.none) }

    struct Empty: Decodable {}
    private struct ErrorWrapper: Decodable { struct E: Decodable { var code: String; var message: String? }; var error: E }

    private func send<T: Decodable, B: Encodable>(_ method: String, _ path: String, body: B?, retried: Bool = false) async throws -> T {
        let token = SupabaseAuth.shared.isSignedIn ? try await SupabaseAuth.shared.accessToken() : nil
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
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
            return try await send(method, path, body: body, retried: true)
        }
        guard (200..<300).contains(status) else {
            if let w = try? decoder.decode(ErrorWrapper.self, from: data) { throw APIError(code: w.error.code, message: w.error.message) }
            throw APIError(code: status == 401 ? "UNAUTHENTICATED" : "INTERNAL")
        }
        if T.self == Empty.self || data.isEmpty { return try decoder.decode(T.self, from: Data("{}".utf8)) }
        return try decoder.decode(T.self, from: data)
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
