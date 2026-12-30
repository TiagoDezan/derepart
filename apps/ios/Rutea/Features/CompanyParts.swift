import MapKit
import SwiftUI

/// What the screens of a manager share: the people, the routes of the day and where the drivers are.
@MainActor
final class CompanyModel: ObservableObject {
    @Published var company: CompanyDto
    @Published var members: [CompanyMemberDto] = []
    @Published var routes: [RouteSummaryDto] = []
    @Published var positions: [DriverPositionDto] = []
    /// Routes with their stops, for the maps.
    @Published var details: [String: RouteDto] = [:]
    @Published var day = Calendar.current.startOfDay(for: .now)
    @Published var loaded = false
    let app: AppModel

    init(_ company: CompanyDto, app: AppModel) { self.company = company; self.app = app }

    var backend: Backend { app.backend }
    var myId: String? { app.me?.user.id }
    var drivers: [CompanyMemberDto] { members.filter { $0.role == .driver } }

    func color(_ id: String?) -> Color {
        let palette: [UInt32] = [0x0B7A55, 0xB45309, 0x1D4ED8, 0x7C3AED, 0xBE185D, 0x0E7490, 0x4D7C0F, 0x9F1239]
        guard let i = members.map(\.userId).sorted().firstIndex(of: id ?? "") else { return Color(hex: 0x5A6670) }
        return Color(hex: palette[i % palette.count])
    }

    func loadMembers() async {
        do { members = try await backend.members(company.id); app.teamSkills = Skill.union(members.map { $0.skills ?? [] }) } catch { report(error) }
    }

    func loadRoutes() async {
        let wanted = day
        do {
            let fresh = try await backend.companyRoutes(company.id, day: Day.text(wanted))
            guard wanted == day else { return }
            routes = fresh
            loaded = true
        } catch { report(error) }
    }

    /// Today's route of a driver, whatever day is on screen: the one being driven, or the next one.
    func todayRoutes() async -> [RouteSummaryDto] {
        if Calendar.current.isDateInToday(day), loaded { return routes }
        return (try? await backend.companyRoutes(company.id, day: Day.text(.now))) ?? []
    }

    func loadPositions() async { if let p = try? await backend.positions(company.id) { positions = p } }

    func loadDetails(_ ids: [String]) async {
        for id in ids { if let r = try? await backend.route(id) { details[id] = r } }
    }

    /// Without network the screen keeps what it had and tries again by itself.
    func report(_ error: Error) {
        if (error as? APIError)?.code != "OFFLINE", !(error is CancellationError), (error as? URLError)?.code != .cancelled { app.error = error.localizedDescription }
    }

    func perform(_ work: () async throws -> Void) async -> Bool {
        do { try await work(); return true } catch { app.error = error.localizedDescription; return false }
    }
}

struct Avatar: View {
    let name: String
    let color: Color
    var size: CGFloat = 36
    var body: some View {
        Text(name.prefix(1).uppercased())
            .font(.system(size: size * 0.42, weight: .bold)).foregroundStyle(.white)
            .frame(width: size, height: size).background(color, in: Circle())
            .accessibilityHidden(true)
    }
}

/// Icon or avatar, two lines and something at the end; the look of the rows in Hoy.
struct InfoRow<Lead: View, Trail: View>: View {
    let title: String
    var detail: String?
    @ViewBuilder var lead: Lead
    @ViewBuilder var trail: Trail

    var body: some View {
        HStack(spacing: 12) {
            lead
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.system(size: 15, weight: .bold)).foregroundStyle(Theme.ink)
                if let detail { Text(detail).font(.system(size: 13)).foregroundStyle(Theme.muted) }
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 4)
            trail
        }
        .padding(.horizontal, 14).padding(.vertical, 12)
        .contentShape(Rectangle())
    }
}

extension InfoRow where Lead == IconTile {
    init(icon: String, title: String, detail: String? = nil, @ViewBuilder trail: () -> Trail) {
        self.init(title: title, detail: detail, lead: { IconTile(icon: icon) }, trail: trail)
    }
}

struct IconTile: View {
    let icon: String
    var size: CGFloat = 38
    var body: some View {
        Image(systemName: icon).font(.system(size: size * 0.42, weight: .bold)).foregroundStyle(Theme.softInk)
            .frame(width: size, height: size).background(Theme.soft, in: RoundedRectangle(cornerRadius: size * 0.3, style: .continuous))
            .accessibilityHidden(true)
    }
}

struct Chevron: View {
    var body: some View { Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.muted).accessibilityHidden(true) }
}

/// Rows with lines between them, in one card.
struct RowCard<Content: View>: View {
    @ViewBuilder var content: Content
    var body: some View {
        VStack(spacing: 0) { content }
            .background(Theme.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.line))
    }
}

struct RowLine: View { var body: some View { Divider().overlay(Theme.line) } }

struct SectionLabel: View {
    let text: LocalizedStringKey
    init(_ text: LocalizedStringKey) { self.text = text }
    var body: some View {
        Text(text).font(.system(size: 13, weight: .bold)).textCase(.uppercase).foregroundStyle(Theme.muted)
            .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 4).padding(.top, 6)
            .accessibilityAddTraits(.isHeader)
    }
}

struct Footnote: View {
    let text: LocalizedStringKey
    init(_ text: LocalizedStringKey) { self.text = text }
    var body: some View { Text(text).font(.system(size: 13)).foregroundStyle(Theme.muted).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 6) }
}

struct Plate: View {
    let text: String
    var body: some View {
        Text(text).font(.system(size: 13, weight: .bold)).monospacedDigit().foregroundStyle(Theme.ink).lineLimit(1).fixedSize()
            .padding(.horizontal, 7).padding(.vertical, 3)
            .overlay(RoundedRectangle(cornerRadius: 6, style: .continuous).stroke(Theme.ink, lineWidth: 1.5))
            .accessibilityLabel("Matrícula \(text)")
    }
}

struct ProgressLine: View {
    let value: Double
    var color: Color = Theme.primary
    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(Theme.surface2)
                Capsule().fill(color).frame(width: g.size.width * min(1, max(0, value)))
            }
        }
        .frame(height: 7)
        .accessibilityHidden(true)
    }
}

extension RouteSummaryDto {
    var closed: Int { deliveriesDone + deliveriesFailed }
    var progress: Double { deliveriesTotal == 0 ? 0 : Double(closed) / Double(deliveriesTotal) }
    /// "14 de 22 entregas · 1 no entregada", or when it leaves.
    var progressText: String {
        if status == .draft || status == .planned {
            return [Fmt.stops(deliveriesTotal), departTime.map { String(localized: "sale a las \($0)") }].compactMap { $0 }.joined(separator: " · ")
        }
        return [String(localized: "\(deliveriesDone) de \(deliveriesTotal) entregas"), deliveriesFailed > 0 ? String(localized: "\(deliveriesFailed) sin entregar") : nil].compactMap { $0 }.joined(separator: " · ")
    }
}

struct RouteStatePill: View {
    let route: RouteSummaryDto
    var body: some View {
        if route.driver == nil, route.status != .completed {
            Pill(text: String(localized: "Sin asignar"), background: Theme.warnBg, foreground: Theme.warnInk)
        } else {
            switch route.status {
            case .in_progress: Pill(text: String(localized: "En ruta"), background: Theme.soft, foreground: Theme.softInk)
            case .planned: Pill(text: String(localized: "Lista"))
            default: Pill(text: route.status.label)
            }
        }
    }
}

/// Screen with cards that scroll and, below, the main action.
struct CardScreen<Content: View, Bottom: View>: View {
    @EnvironmentObject var model: AppModel
    let title: String
    @ViewBuilder var content: Content
    @ViewBuilder var bottom: Bottom

    var body: some View {
        ScrollView { VStack(spacing: 12) { content }.padding(.horizontal, 16).padding(.vertical, 12) }
            .background(Theme.background)
            .safeAreaInset(edge: .bottom) { VStack(spacing: 8) { bottom }.padding(.horizontal, 16).padding(.bottom, 8).background(Theme.background) }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { model.hideTabBar = true }
    }
}

extension CardScreen where Bottom == EmptyView {
    init(title: String, @ViewBuilder content: () -> Content) { self.init(title: title, content: content, bottom: { EmptyView() }) }
}

/// Big icon, title and one sentence.
struct Hero: View {
    let icon: String
    let title: String
    let text: String
    var body: some View {
        VStack(spacing: 10) {
            IconTile(icon: icon, size: 72)
            Text(title).font(.system(size: 24, weight: .heavy)).foregroundStyle(Theme.ink).padding(.top, 6)
            Text(text).font(.system(size: 16)).foregroundStyle(Theme.muted)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 10).padding(.vertical, 20)
    }
}

/// Runs something now and every few seconds while the screen is in front.
struct Polling: ViewModifier {
    @Environment(\.scenePhase) private var phase
    let seconds: Double
    let action: () async -> Void
    func body(content: Content) -> some View {
        content.task(id: phase) {
            guard phase == .active else { return }
            while !Task.isCancelled {
                await action()
                try? await Task.sleep(for: .seconds(seconds))
            }
        }
    }
}

extension View {
    func polling(every seconds: Double, _ action: @escaping () async -> Void) -> some View { modifier(Polling(seconds: seconds, action: action)) }
}
