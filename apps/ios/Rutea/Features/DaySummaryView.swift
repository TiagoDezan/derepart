import SwiftUI

/// What was done on one day, with PDF and spreadsheet to send to the company.
struct DaySummaryView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let day: Date
    @State private var summary: DaySummary?
    @State private var pdf: URL?
    @State private var csv: URL?
    @State private var incomplete = false
    @State private var proof: DeliveryProof?
    @State private var adding: DeliveryDto?
    @State private var remote: String?
    /// Routes that are of a company.
    @State private var companies: [String: NamedRef] = [:]
    @State private var paywall: PaywallReason?

    var body: some View {
        NavigationStack {
            ScrollView {
                if let s = summary {
                    VStack(alignment: .leading, spacing: 14) {
                        Text(s.title).font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink)
                        if incomplete {
                            Label("Sin conexión: puede faltar alguna ruta de este día.", systemImage: "wifi.slash")
                                .font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.warnInk)
                        }
                        LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10), GridItem(.flexible())], spacing: 10) {
                            ForEach(s.totals, id: \.0) { t in
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(t.1).font(.system(size: 20, weight: .heavy)).foregroundStyle(Theme.ink).lineLimit(1).minimumScaleFactor(0.6)
                                    Text(t.0).font(.system(size: 12)).foregroundStyle(Theme.muted).lineLimit(1).minimumScaleFactor(0.7)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading).padding(12)
                                .background(Theme.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            }
                        }
                        HStack(spacing: 10) {
                            if !model.isPro {
                                Button { paywall = .export } label: { Label("PDF", systemImage: "sparkles") }.buttonStyle(PrimaryButtonStyle(height: 48)).accessibilityIdentifier("summary.pdf")
                                Button { paywall = .export } label: { Label("Excel (CSV)", systemImage: "sparkles") }.buttonStyle(SecondaryButtonStyle()).accessibilityIdentifier("summary.csv")
                            } else {
                            if let pdf { ShareLink(item: pdf) { Label("PDF", systemImage: "square.and.arrow.up") }.buttonStyle(PrimaryButtonStyle(height: 48)).accessibilityIdentifier("summary.pdf") }
                            if let csv { ShareLink(item: csv) { Label("Excel (CSV)", systemImage: "tablecells") }.buttonStyle(SecondaryButtonStyle()).accessibilityIdentifier("summary.csv") }
                            }
                        }
                        VStack(spacing: 0) {
                            ForEach(s.rows) { r in
                                row(r)
                                if r.id != s.rows.last?.id { Divider().overlay(Theme.line).padding(.leading, 62) }
                            }
                        }
                        .background(Theme.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    }
                    .padding(16)
                } else {
                    ProgressView().padding(40).frame(maxWidth: .infinity)
                }
            }
            .background(Theme.background)
            .navigationTitle("Resumen del día")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cerrar") { dismiss() } } }
            .sheet(item: $proof) { ProofView(proof: $0, routeId: model.records.proofs[$0.id] == nil ? remote : nil) }
            .sheet(item: $paywall) { PaywallView(reason: $0) }
            .sheet(item: $adding) { ProofCaptureView(delivery: $0, company: companies[$0.routeId]) }
            .task(id: model.records.proofs.count) { await load() }
        }
    }

    private func row(_ r: DaySummary.Row) -> some View {
        HStack(spacing: 10) {
            Text(r.time.map(Fmt.time) ?? "—").font(.system(size: 13, weight: .semibold)).monospacedDigit().foregroundStyle(Theme.muted).frame(width: 42, alignment: .leading)
            VStack(alignment: .leading, spacing: 2) {
                Text(r.recipient ?? r.address).font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.ink).lineLimit(1)
                if r.recipient != nil { Text(r.address).font(.system(size: 13)).foregroundStyle(Theme.muted).lineLimit(1) }
                Text([r.status.label, r.reason?.label].compactMap { $0 }.joined(separator: " · "))
                    .font(.system(size: 13, weight: .semibold)).foregroundStyle(r.status == .failed ? Theme.danger : r.status == .delivered ? Theme.success : Theme.muted)
            }
            Spacer(minLength: 0)
            if let p = r.proof {
                Button { remote = r.delivery.routeId; proof = p } label: { Image(systemName: "checkmark.seal").font(.system(size: 20)).foregroundStyle(Theme.primary).frame(width: 44, height: 44) }
                    .accessibilityLabel("Ver comprobante").accessibilityIdentifier("summary.proof")
            } else if r.status == .delivered {
                Button { if model.proves(companies[r.delivery.routeId]) { adding = r.delivery } else { paywall = .proof } } label: { Image(systemName: "camera").font(.system(size: 18)).foregroundStyle(Theme.muted).frame(width: 44, height: 44) }
                    .accessibilityLabel("Añadir comprobante").accessibilityIdentifier("summary.addProof")
            }
        }
        .padding(.horizontal, 12).padding(.vertical, 8)
    }

    private func load() async {
        let calendar = Calendar.current
        func sameDay(_ iso: String?) -> Bool { iso.flatMap(Fmt.parse).map { calendar.isDate($0, inSameDayAs: day) } ?? false }
        await model.flushOutbox()
        var found: [RouteDto] = []
        do {
            for r in try await model.backend.routes() where r.status != .draft && sameDay(r.startedAt ?? r.createdAt) {
                found.append(try await model.backend.route(r.id))
            }
        } catch { incomplete = true }
        // The route on screen may have marks the server hasn't received yet.
        if let mine = model.route, sameDay(mine.startedAt ?? mine.createdAt) {
            if let i = found.firstIndex(where: { $0.id == mine.id }) { if !model.pendingEvents.isEmpty { found[i] = mine } } else { found.append(mine) }
        }
        found.sort { ($0.startedAt ?? $0.createdAt) < ($1.startedAt ?? $1.createdAt) }
        companies = Dictionary(found.compactMap { r in r.company.map { (r.id, $0) } }) { a, _ in a }
        let s = DaySummary(day: day, routes: found, proofs: model.records.proofs)
        pdf = s.pdf()
        csv = s.csv()
        summary = s
    }
}
