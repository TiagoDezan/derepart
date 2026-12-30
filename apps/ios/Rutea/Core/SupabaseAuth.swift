import CryptoKit
import Foundation

/// Public settings of the Rutea backend (no secrets: the publishable key is meant to ship in apps).
enum AppConfig {
    /// Rutea API (apps/api). In Debug it can be overridden with the launch argument `-apiBaseURL http://…`.
    static var apiURL: URL {
        #if DEBUG
        if let s = UserDefaults.standard.string(forKey: "apiBaseURL"), let u = URL(string: s), u.scheme != nil { return u }
        #endif
        return URL(string: "https://rutea-api.noobperdido.com")!
    }

    static let supabaseURL = URL(string: "https://xpdqvvinserdxgbmvjmv.supabase.co")!
    static let supabaseKey = "sb_publishable_-qV3gfKqOoSxlWZd5xJ1sg_NkZ8S0uu"
}

/// Accounts live in Supabase Auth (same as the web app). Sign-up and password reset use the
/// 6-digit code from the e-mail, so everything happens inside the app, without links.
/// Tokens are kept in the Keychain; the API verifies the access token on every request.
actor SupabaseAuth {
    static let shared = SupabaseAuth()

    struct Session: Codable {
        var accessToken: String
        var refreshToken: String
        var expiresAt: Date
    }

    enum OtpType: String { case signup, recovery }

    private var refreshing: Task<Session, Error>?

    nonisolated var isSignedIn: Bool { testToken != nil || Keychain.read("sb.session") != nil }

    /// Debug only: `-apiToken …` signs in to a local API that keeps its own accounts (see `apiBaseURL`).
    private nonisolated var testToken: String? {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "apiToken")
        #else
        return nil
        #endif
    }

    private var stored: Session? {
        get { Keychain.read("sb.session").flatMap { try? JSONDecoder().decode(Session.self, from: Data($0.utf8)) } }
        set {
            if let newValue, let data = try? JSONEncoder().encode(newValue) { Keychain.save(String(decoding: data, as: UTF8.self), for: "sb.session") }
            else { Keychain.delete("sb.session") }
        }
    }

    // MARK: - Flows

    func signIn(email: String, password: String) async throws {
        try await store(post("token?grant_type=password", ["email": email, "password": password]))
    }

    /// Returns true when the account is ready (e-mail confirmation off); false when a code was sent.
    func signUp(name: String, email: String, password: String) async throws -> Bool {
        struct Body: Encodable { var email: String; var password: String; var data: [String: String] }
        let data = try await post("signup", Body(email: email, password: password, data: ["name": name]))
        if let s = try? decodeSession(data) { stored = s; return true }
        return false
    }

    /// Sign in with Apple: the identity token is exchanged for a Supabase session. Apple only
    /// sends the name on the first sign-in, so it is saved in the account right away.
    func signInWithApple(idToken: String, nonce: String, fullName: String?) async throws {
        try await store(post("token?grant_type=id_token", ["provider": "apple", "id_token": idToken, "nonce": nonce]))
        guard let fullName, !fullName.isEmpty else { return }
        struct Body: Encodable { var data: [String: String] }
        if (try? await request("PUT", "user", Body(data: ["name": fullName]), bearer: try await accessToken())) != nil {
            _ = try? await refresh() // new access token carries the name for the API profile
        }
    }

    /// Random nonce for Sign in with Apple: Apple gets its SHA-256, Supabase the raw value.
    nonisolated static func makeNonce() -> (raw: String, hashed: String) {
        let chars = Array("0123456789ABCDEFGHIJKLMNOPQRSTUVXYZabcdefghijklmnopqrstuvwxyz-._")
        var rng = SystemRandomNumberGenerator()
        let raw = String((0..<32).map { _ in chars.randomElement(using: &rng)! })
        let hashed = SHA256.hash(data: Data(raw.utf8)).map { String(format: "%02x", $0) }.joined()
        return (raw, hashed)
    }

    func verify(email: String, code: String, type: OtpType) async throws {
        try await store(post("verify", ["email": email, "token": code, "type": type.rawValue]))
    }

    func resendSignupCode(email: String) async throws {
        _ = try await post("resend", ["email": email, "type": "signup"])
    }

    func sendRecoveryCode(email: String) async throws {
        _ = try await post("recover", ["email": email])
    }

    /// After `verify(type: .recovery)` the user is signed in and can choose a new password.
    func updatePassword(_ password: String) async throws {
        _ = try await request("PUT", "user", ["password": password], bearer: try await accessToken())
    }

    func signOut() async {
        if let s = stored { _ = try? await request("POST", "logout", [String: String](), bearer: s.accessToken) }
        stored = nil
    }

    func clear() { stored = nil }

    /// A valid access token, refreshed when it is about to expire. Nil when signed out.
    func accessToken() async throws -> String {
        if let testToken { return testToken }
        guard let s = stored else { throw APIError(code: "UNAUTHENTICATED") }
        if s.expiresAt.timeIntervalSinceNow > 60 { return s.accessToken }
        return try await refresh().accessToken
    }

    /// Forces a refresh (after a 401). Concurrent callers share one request.
    @discardableResult
    func refresh() async throws -> Session {
        if let refreshing { return try await refreshing.value }
        guard let s = stored else { throw APIError(code: "UNAUTHENTICATED") }
        let task = Task { () throws -> Session in
            do {
                let data = try await post("token?grant_type=refresh_token", ["refresh_token": s.refreshToken])
                return try decodeSession(data)
            } catch let e as APIError where e.code != "OFFLINE" {
                throw APIError(code: "UNAUTHENTICATED")
            }
        }
        refreshing = task
        defer { refreshing = nil }
        do {
            let fresh = try await task.value
            stored = fresh
            return fresh
        } catch let e as APIError where e.code == "UNAUTHENTICATED" {
            stored = nil
            throw e
        }
    }

    // MARK: - HTTP

    private func store(_ data: Data) throws { stored = try decodeSession(data) }

    private nonisolated func decodeSession(_ data: Data) throws -> Session {
        struct R: Decodable { var access_token: String; var refresh_token: String; var expires_in: Double }
        let r = try JSONDecoder().decode(R.self, from: data)
        return Session(accessToken: r.access_token, refreshToken: r.refresh_token, expiresAt: Date().addingTimeInterval(r.expires_in))
    }

    private func post<B: Encodable>(_ path: String, _ body: B) async throws -> Data {
        try await request("POST", path, body, bearer: nil)
    }

    private func request<B: Encodable>(_ method: String, _ path: String, _ body: B, bearer: String?) async throws -> Data {
        var req = URLRequest(url: URL(string: "auth/v1/\(path)", relativeTo: AppConfig.supabaseURL)!)
        req.httpMethod = method
        req.timeoutInterval = 30
        req.setValue(AppConfig.supabaseKey, forHTTPHeaderField: "apikey")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let bearer { req.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization") }
        req.httpBody = try JSONEncoder().encode(body)
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await URLSession.shared.data(for: req)
        } catch let err as URLError where [.notConnectedToInternet, .networkConnectionLost, .cannotConnectToHost, .timedOut].contains(err.code) {
            throw APIError.offline
        }
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else { throw Self.error(from: data, status: status) }
        return data
    }

    /// Supabase Auth error codes → Spanish messages.
    static func error(from data: Data, status: Int) -> APIError {
        struct E: Decodable { var error_code: String?; var code: String?; var msg: String?; var error: String? }
        let e = try? JSONDecoder().decode(E.self, from: data)
        let code = e?.error_code ?? e?.error ?? (status == 429 ? "over_request_rate_limit" : "unknown")
        let msg: String
        switch code {
        case "invalid_credentials", "invalid_grant": msg = "Correo o contraseña incorrectos."
        case "email_not_confirmed": return APIError(code: "EMAIL_NOT_CONFIRMED", message: String(localized: "Confirma tu correo con el código que te hemos enviado."))
        case "user_already_exists", "email_exists": msg = String(localized: "Ya hay una cuenta con ese correo. Entra o recupera la contraseña.")
        case "weak_password": msg = String(localized: "La contraseña es demasiado débil. Usa al menos 8 caracteres.")
        case "otp_expired": msg = String(localized: "El código no es correcto o ha caducado. Pide uno nuevo.")
        case "validation_failed", "email_address_invalid": msg = String(localized: "Revisa el correo electrónico.")
        case "over_email_send_rate_limit", "over_request_rate_limit": msg = String(localized: "Demasiados intentos. Espera un momento.")
        case "same_password": msg = String(localized: "La nueva contraseña debe ser distinta de la anterior.")
        case "signup_disabled": msg = String(localized: "Ahora mismo no se pueden crear cuentas.")
        default: msg = String(localized: "Algo ha fallado. Inténtalo de nuevo.")
        }
        return APIError(code: code.uppercased(), message: msg)
    }
}
