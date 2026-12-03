import SwiftUI

struct WelcomeView: View {
    @EnvironmentObject var model: AppModel
    @State private var email = ""
    @State private var password = ""
    @State private var showLogin = false
    @State private var server = UserDefaults.standard.string(forKey: "apiBaseURL") ?? ""

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                Spacer(minLength: 40)
                AppMark(size: 88)
                VStack(alignment: .leading, spacing: 10) {
                    Text("Fotografía las etiquetas.\nRutea calcula el mejor orden.")
                        .font(.system(size: 32, weight: .heavy))
                        .foregroundStyle(Theme.ink)
                    Text("Para repartidores: lee las direcciones con la cámara, ordena las paradas y te lleva con Google Maps, Waze o Apple Maps.")
                        .font(.system(size: 17))
                        .foregroundStyle(Theme.muted)
                }
                VStack(spacing: 12) {
                    feature("viewfinder", "Escanea etiquetas seguidas", "La lectura se hace en el iPhone.")
                    feature("point.topleft.down.to.point.bottomright.curvepath", "La mejor ruta de verdad", "Prioridades, horarios y tres perfiles.")
                    feature("wifi.slash", "Funciona sin conexión", "Las entregas se envían cuando vuelve la red.")
                }

                if showLogin {
                    VStack(spacing: 12) {
                        TextField("Correo electrónico", text: $email)
                            .textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never)
                            .padding(14).background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
                        SecureField("Contraseña", text: $password)
                            .textContentType(.password)
                            .padding(14).background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
                        TextField("Servidor (https://…)", text: $server)
                            .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                            .font(.system(size: 14))
                            .padding(14).background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
                        Button {
                            UserDefaults.standard.set(server.trimmingCharacters(in: .whitespaces), forKey: "apiBaseURL")
                            Task { await model.signIn(email: email, password: password) }
                        } label: {
                            if model.busy { ProgressView().tint(Theme.onPrimary) } else { Text("Entrar") }
                        }
                        .buttonStyle(PrimaryButtonStyle())
                        .disabled(email.isEmpty || password.isEmpty || model.busy)
                    }
                } else {
                    VStack(spacing: 12) {
                        Button("Probar sin cuenta") { model.startDemo() }
                            .buttonStyle(PrimaryButtonStyle())
                        Button("Ya tengo cuenta") { withAnimation { showLogin = true } }
                            .buttonStyle(SecondaryButtonStyle(height: 52))
                    }
                }
            }
            .padding(24)
        }
        .background(Theme.background)
    }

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
