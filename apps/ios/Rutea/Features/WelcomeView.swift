import AuthenticationServices
import SwiftUI

struct WelcomeView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.colorScheme) private var colorScheme
    @State private var appleNonce = ""

    enum Step: Equatable { case intro, login, signup, verify, forgot, reset }
    @State private var step: Step = .intro
    @State private var name = ""
    @State private var email = ""
    @State private var password = ""
    @State private var code = ""
    @State private var working = false
    @State private var info: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                Spacer(minLength: 40)
                AppMark(size: 88)
                if step == .intro {
                    VStack(alignment: .leading, spacing: 10) {
                        Text(String(localized: "Fotografía las etiquetas.\nRutea calcula el mejor orden."))
                            .font(.system(size: 32, weight: .heavy))
                            .foregroundStyle(Theme.ink)
                        Text("Para repartidores: lee las direcciones con la cámara, ordena las paradas y te lleva con Google Maps, Waze o Apple Maps.")
                            .font(.system(size: 17))
                            .foregroundStyle(Theme.muted)
                    }
                    VStack(spacing: 12) {
                        feature("viewfinder", String(localized: "Escanea etiquetas seguidas"), String(localized: "La lectura se hace en el iPhone."))
                        feature("point.topleft.down.to.point.bottomright.curvepath", String(localized: "La mejor ruta de verdad"), String(localized: "Prioridades, horarios y tres perfiles."))
                        feature("wifi.slash", String(localized: "Funciona sin conexión"), String(localized: "Las entregas se envían cuando vuelve la red."))
                    }
                    VStack(spacing: 12) {
                        appleButton
                        Button("Crear cuenta gratis") { go(.signup) }.buttonStyle(PrimaryButtonStyle())
                        Button("Ya tengo cuenta") { go(.login) }.buttonStyle(SecondaryButtonStyle(height: 52))
                        Button("Probar sin cuenta") { model.startDemo() }
                            .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.primary)
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                } else {
                    form
                }
            }
            .padding(24)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Theme.background)
    }

    @ViewBuilder private var form: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.system(size: 28, weight: .heavy)).foregroundStyle(Theme.ink)
            if let subtitle { Text(subtitle).font(.system(size: 15)).foregroundStyle(Theme.muted) }
        }
        VStack(spacing: 12) {
            switch step {
            case .login:
                emailField
                passwordField(String(localized: "Contraseña"), new: false)
                action(String(localized: "Entrar"), enabled: valid(email) && !password.isEmpty) { try await SupabaseAuth.shared.signIn(email: mail, password: password); await model.didSignIn() }
                link(String(localized: "He olvidado la contraseña")) { go(.forgot) }
                link(String(localized: "Crear cuenta")) { go(.signup) }
            case .signup:
                field(String(localized: "Nombre"), $name).textContentType(.name)
                emailField
                passwordField(String(localized: "Contraseña (mín. 8 caracteres)"), new: true)
                action(String(localized: "Crear cuenta"), enabled: !name.trimmed.isEmpty && valid(email) && password.count >= 8) {
                    if try await SupabaseAuth.shared.signUp(name: name.trimmed, email: email, password: password) { await model.didSignIn() } else { step = .verify }
                }
                Text("Al crear la cuenta aceptas la [política de privacidad](https://studio.noobperdido.com/policies/rutea).")
                    .font(.system(size: 12)).foregroundStyle(Theme.muted).tint(Theme.primary)
                link(String(localized: "Ya tengo cuenta")) { go(.login) }
            case .verify:
                codeField
                action(String(localized: "Confirmar"), enabled: code.count >= 6) { try await SupabaseAuth.shared.verify(email: mail, code: code, type: .signup); await model.didSignIn() }
                link(String(localized: "Reenviar el código")) { try await SupabaseAuth.shared.resendSignupCode(email: mail); info = String(localized: "Te hemos enviado un código nuevo.") }
            case .forgot:
                emailField
                action(String(localized: "Enviar código"), enabled: valid(email)) { try await SupabaseAuth.shared.sendRecoveryCode(email: mail); code = ""; password = ""; step = .reset }
            case .reset:
                codeField
                passwordField(String(localized: "Nueva contraseña (mín. 8 caracteres)"), new: true)
                action(String(localized: "Cambiar contraseña"), enabled: code.count >= 6 && password.count >= 8) {
                    try await SupabaseAuth.shared.verify(email: mail, code: code, type: .recovery)
                    try await SupabaseAuth.shared.updatePassword(password)
                    await model.didSignIn()
                }
            case .intro: EmptyView()
            }
            if let info { Text(info).font(.system(size: 14)).foregroundStyle(Theme.softInk) }
            link(String(localized: "Volver")) { go(.intro) }
        }
    }

    private var title: String {
        switch step {
        case .login: String(localized: "Entrar")
        case .signup: String(localized: "Crea tu cuenta")
        case .verify: String(localized: "Revisa tu correo")
        case .forgot: String(localized: "Recuperar contraseña")
        case .reset: String(localized: "Nueva contraseña")
        case .intro: ""
        }
    }

    private var subtitle: String? {
        switch step {
        case .verify, .reset: String(localized: "Escribe el código que te hemos enviado a \(email).")
        case .forgot: String(localized: "Te enviaremos un código a tu correo.")
        case .signup: String(localized: "Gratis hasta 10 paradas por ruta.")
        default: nil
        }
    }

    private var appleButton: some View {
        SignInWithAppleButton(.continue) { request in
            let nonce = SupabaseAuth.makeNonce()
            appleNonce = nonce.raw
            request.requestedScopes = [.fullName, .email]
            request.nonce = nonce.hashed
        } onCompletion: { result in
            switch result {
            case .success(let auth):
                guard let credential = auth.credential as? ASAuthorizationAppleIDCredential,
                      let data = credential.identityToken, let token = String(data: data, encoding: .utf8) else {
                    model.error = String(localized: "No se ha podido entrar con Apple. Inténtalo de nuevo.")
                    return
                }
                let name = credential.fullName.map { PersonNameComponentsFormatter().string(from: $0) }?.trimmed
                let nonce = appleNonce
                run {
                    try await SupabaseAuth.shared.signInWithApple(idToken: token, nonce: nonce, fullName: name)
                    await model.didSignIn()
                }
            case .failure(let error):
                if (error as? ASAuthorizationError)?.code != .canceled {
                    model.error = String(localized: "No se ha podido entrar con Apple. Inténtalo de nuevo.")
                }
            }
        }
        .signInWithAppleButtonStyle(colorScheme == .dark ? .white : .black)
        .frame(height: 52)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .disabled(working)
    }

    private var emailField: some View {
        field(String(localized: "Correo electrónico"), $email).textContentType(.username).keyboardType(.emailAddress)
    }

    private var codeField: some View {
        field(String(localized: "Código"), $code).textContentType(.oneTimeCode).keyboardType(.numberPad).font(.system(size: 22, weight: .bold).monospacedDigit())
    }

    private func passwordField(_ label: String, new: Bool) -> some View {
        SecureField(label, text: $password)
            .textContentType(new ? .newPassword : .password)
            .padding(14).background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
    }

    private func field(_ label: String, _ text: Binding<String>) -> some View {
        TextField(label, text: text)
            .textInputAutocapitalization(label == String(localized: "Nombre") ? .words : .never).autocorrectionDisabled()
            .padding(14).background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
    }

    private func action(_ title: String, enabled: Bool, _ work: @escaping () async throws -> Void) -> some View {
        Button { run(work) } label: {
            if working || model.busy { ProgressView().tint(Theme.onPrimary) } else { Text(title) }
        }
        .buttonStyle(PrimaryButtonStyle())
        .disabled(!enabled || working)
    }

    private func link(_ title: String, _ work: @escaping () async throws -> Void) -> some View {
        Button(title) { run(work) }
            .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.primary)
            .frame(maxWidth: .infinity, minHeight: 44)
            .disabled(working)
    }

    private func run(_ work: @escaping () async throws -> Void) {
        Task {
            working = true
            info = nil
            defer { working = false }
            do {
                try await work()
            } catch let e as APIError where e.code == "EMAIL_NOT_CONFIRMED" {
                try? await SupabaseAuth.shared.resendSignupCode(email: mail)
                code = ""
                step = .verify
            } catch {
                model.error = error.localizedDescription
            }
        }
    }

    private func go(_ s: Step) {
        info = nil
        if s != .reset { code = "" }
        withAnimation { step = s }
    }

    private var mail: String { email.trimmed.lowercased() }

    private func valid(_ e: String) -> Bool { e.contains("@") && e.contains(".") && e.count >= 5 }

    private func feature(_ icon: String, _ title: String, _ text: String) -> some View {
        HStack(spacing: 14) {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(Theme.softInk)
                .frame(width: 44, height: 44)
                .background(Theme.soft, in: RoundedRectangle(cornerRadius: 14))
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.system(size: 16, weight: .bold)).foregroundStyle(Theme.ink)
                Text(text).font(.system(size: 14)).foregroundStyle(Theme.muted)
            }
            Spacer()
        }
    }
}

private extension String { var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) } }

/// The Rutea mark: Derepart's pin with a parcel inside, on mint.
struct AppMark: View {
    var size: CGFloat = 64
    var body: some View {
        RoundedRectangle(cornerRadius: size * 0.225, style: .continuous)
            .fill(Theme.mint)
            .frame(width: size, height: size)
            .overlay(PinShape().fill(Color(hex: 0x0E1A1F)).padding(size * 0.12))
            .overlay(BoxShape().fill(Theme.mint).padding(size * 0.12))
            .accessibilityHidden(true)
    }
}

struct PinShape: Shape {
    func path(in rect: CGRect) -> Path {
        let s = min(rect.width, rect.height) / 100
        func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: rect.minX + x * s, y: rect.minY + y * s) }
        var path = Path()
        path.move(to: p(50, 8))
        path.addCurve(to: p(17, 40), control1: p(31, 8), control2: p(17, 22))
        path.addCurve(to: p(50, 92), control1: p(17, 63), control2: p(50, 92))
        path.addCurve(to: p(83, 40), control1: p(50, 92), control2: p(83, 63))
        path.addCurve(to: p(50, 8), control1: p(83, 22), control2: p(69, 8))
        return path
    }
}

struct BoxShape: Shape {
    func path(in rect: CGRect) -> Path {
        let s = min(rect.width, rect.height) / 100
        func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: rect.minX + x * s, y: rect.minY + y * s) }
        var path = Path()
        path.addLines([p(35, 32), p(50, 24.5), p(65, 32), p(65, 48), p(50, 55.5), p(35, 48)])
        path.closeSubpath()
        return path
    }
}
