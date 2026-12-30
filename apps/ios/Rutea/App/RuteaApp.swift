import SwiftUI

@main
struct RuteaApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var phase
    @StateObject private var model = AppModel.shared
    @StateObject private var store = Store()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .environmentObject(store)
                .environmentObject(model.guidance)
                .preferredColorScheme(model.colorScheme)
                .tint(Theme.primary)
                .onChange(of: store.isPro, initial: true) { _, pro in model.isPro = pro }
                .onOpenURL { model.open($0) }
                .onChange(of: phase) { _, p in if p == .active { model.appOpened(); ArrivalMonitor.shared.update(model.route); Task { await model.sendPending() } } }
                .task {
                    store.onProTransaction = { [model] jws in await model.syncPro(jws) }
                    await store.load()
                }
        }
    }
}

struct RootView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @State private var splash = !ProcessInfo.processInfo.arguments.contains("-noSplash")

    var body: some View {
        ZStack {
            Group {
                switch model.session {
                case .signedOut: WelcomeView()
                case .demo, .signedIn: MainView()
                }
            }
            if splash {
                SplashView { withAnimation(.easeOut(duration: 0.35)) { splash = false } }
                    .transition(.opacity)
                    .zIndex(1)
            }
        }
        .onChange(of: splash, initial: true) { _, on in model.splashing = on }
        .onChange(of: model.paywall) { _, reason in if reason != nil { model.paywallShown() } }
        .onChange(of: model.session) { _, s in
            // After signing in, send the current Pro purchase to the server.
            if s == .signedIn { Task { await store.refreshEntitlements() } }
        }
        .sheet(item: $model.paywall) { reason in
            PaywallView(reason: reason).environmentObject(model).environmentObject(store)
        }
        .alert("Aviso", isPresented: Binding(get: { model.error != nil }, set: { if !$0 { model.error = nil } })) {
            Button("Vale", role: .cancel) {}
        } message: {
            Text(model.error ?? "")
        }
    }
}

enum Tab: Hashable { case hoy, rutas, resumen, ajustes }

struct MainView: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var store: Store
    @Environment(\.scenePhase) private var phase
    @State private var tab: Tab = .hoy
    @State private var scanning = false

    var body: some View {
        ZStack(alignment: .bottom) {
            Group {
                switch tab {
                case .hoy: HoyView(openScanner: { scanning = true })
                case .rutas: RutasView()
                case .resumen: ResumenView()
                case .ajustes: AjustesView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Theme.background)

            if !model.hideTabBar {
                FloatingTabBar(tab: $tab, onScan: { scanning = true })
                    .padding(.horizontal, 16)
                    .padding(.bottom, 6)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.snappy, value: model.hideTabBar)
        .ignoresSafeArea(.keyboard)
        .fullScreenCover(isPresented: $scanning) { ScanView() }
        .onChange(of: model.link, initial: true) { _, link in
            guard let link else { return }
            if link == .scan { model.link = nil; scanning = true } else { scanning = false; tab = .hoy }  // HoyView opens the route
        }
        .task { await model.refresh() }
        .task(id: quiet) {
            guard quiet else { return }
            try? await Task.sleep(for: .seconds(1))
            // Nothing on top of Hoy: not even a sheet of its own.
            let top = UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow?.rootViewController }.first
            guard !Task.isCancelled, top?.presentedViewController == nil, model.offersPro(store) else { return }
            model.paywall = .settings
        }
    }

    /// Hoy is in front, and the App Store has said whether there is a subscription.
    private var quiet: Bool { phase == .active && !model.splashing && store.checked && tab == .hoy && !model.hideTabBar && !scanning }
}

extension View {
    /// Room for the floating menu under the last row. It goes on the scrolling view itself:
    /// a navigation stack doesn't pass on an inset set outside it.
    func aboveMenu(_ on: Bool = true) -> some View {
        safeAreaInset(edge: .bottom, spacing: 0) { Color.clear.frame(height: on ? 96 : 0) }
    }
}

/// Floating menu with the scanner as the central action.
struct FloatingTabBar: View {
    @Binding var tab: Tab
    var onScan: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            item(.hoy, "Hoy", "house.fill")
            item(.rutas, "Rutas", "list.bullet")
            Button(action: onScan) {
                Image(systemName: "viewfinder")
                    .font(.system(size: 26, weight: .semibold))
                    .foregroundStyle(Theme.onMint)
                    .frame(width: 62, height: 62)
                    .background(Theme.mint, in: Circle())
                    .overlay(Circle().stroke(Theme.background, lineWidth: 4))
                    .shadow(color: Theme.mint.opacity(0.45), radius: 10, y: 5)
            }
            .offset(y: -18)
            .frame(maxWidth: .infinity)
            .accessibilityLabel("Escanear etiquetas")
            .accessibilityIdentifier("tab.scan")
            item(.resumen, "Resumen", "chart.line.uptrend.xyaxis")
            item(.ajustes, "Ajustes", "gearshape.fill")
        }
        .frame(height: 68)
        // Border and shadow live in the background, so the raised scan button is drawn above them.
        .background {
            Capsule().fill(Theme.surface)
                .overlay(Capsule().stroke(Theme.line, lineWidth: 1))
                .shadow(color: .black.opacity(0.12), radius: 16, y: 8)
        }
    }

    private func item(_ t: Tab, _ label: LocalizedStringKey, _ icon: String) -> some View {
        Button {
            UISelectionFeedbackGenerator().selectionChanged()
            tab = t
        } label: {
            VStack(spacing: 3) {
                Image(systemName: icon).font(.system(size: 19, weight: .semibold)).frame(height: 24)
                Text(label).font(.system(size: 11, weight: .bold)).lineLimit(1).minimumScaleFactor(0.75)
            }
            .foregroundStyle(tab == t ? Theme.primary : Theme.muted)
            .frame(maxWidth: .infinity, minHeight: 60)
        }
        .accessibilityAddTraits(tab == t ? .isSelected : [])
        .accessibilityIdentifier("tab.\(t)")
    }
}

/// Portrait everywhere except driving mode, which may turn to landscape (phone on a dashboard mount).
final class AppDelegate: NSObject, UIApplicationDelegate {
    static var orientations: UIInterfaceOrientationMask = .portrait

    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        ArrivalMonitor.shared.setUp()
        return true
    }

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.orientations
    }
}

enum Orientation {
    @MainActor static func allow(_ mask: UIInterfaceOrientationMask) {
        guard AppDelegate.orientations != mask else { return }
        AppDelegate.orientations = mask
        for scene in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }) {
            for window in scene.windows { window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations() }
            if mask == .portrait { scene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait)) }
        }
    }
}
