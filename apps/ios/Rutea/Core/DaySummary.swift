import Foundation
import UIKit

/// A day's work, to show and to hand over as PDF or spreadsheet.
struct DaySummary {
    struct Row: Identifiable {
        var id: String { delivery.id }
        var delivery: DeliveryDto
        var time: Date?
        var status: DeliveryStatus
        var reason: FailureReason?
        var recipient: String?
        var address: String
        var proof: DeliveryProof?
    }

    let day: Date
    let rows: [Row]
    let routes: Int
    let distanceM: Double
    let duration: TimeInterval?

    init(day: Date, routes: [RouteDto], proofs: [String: DeliveryProof]) {
        self.day = day
        self.routes = routes.count
        rows = routes.flatMap { r in
            r.ordered.map { d in
                Row(delivery: d, time: d.deliveredAt.flatMap(Fmt.parse), status: d.status, reason: d.status == .failed ? d.failureReason : nil, recipient: d.recipientName,
                    address: [d.line1, d.line2].filter { !$0.isEmpty }.joined(separator: ", "), proof: proofs[d.id] ?? DeliveryProof(d))
            }
        }
        distanceM = routes.reduce(0) { $0 + ($1.actualDistanceM ?? $1.plannedDistanceM ?? 0) }
        let spans = routes.compactMap { r -> TimeInterval? in
            let done = r.deliveries.compactMap { $0.deliveredAt.flatMap(Fmt.parse) }
            guard let from = r.startedAt.flatMap(Fmt.parse) ?? done.min(), let to = r.completedAt.flatMap(Fmt.parse) ?? done.max(), to > from else { return nil }
            return to.timeIntervalSince(from)
        }
        duration = spans.isEmpty ? nil : spans.reduce(0, +)
    }

    func count(_ s: DeliveryStatus) -> Int { rows.filter { $0.status == s }.count }
    var pending: Int { rows.filter(\.status.isOpen).count }
    var title: String { day.formatted(.dateTime.weekday(.wide).day().month(.wide).year()).capitalizedFirst }

    var totals: [(String, String)] {
        [(String(localized: "Entregadas"), "\(count(.delivered))"),
         (String(localized: "No entregadas"), "\(count(.failed))"),
         (String(localized: "Saltadas"), "\(count(.skipped))"),
         (String(localized: "Distancia"), Fmt.distance(distanceM)),
         (String(localized: "Tiempo"), Fmt.duration(duration))]
    }

    private var fileName: String { "Rutea " + day.formatted(.iso8601.year().month().day()) }

    private func file(_ ext: String, _ data: Data) -> URL? {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("\(fileName).\(ext)")
        return (try? data.write(to: url, options: .atomic)) == nil ? nil : url
    }

    // MARK: - Spreadsheet

    /// Semicolons and a byte order mark: that is how Excel opens it right in Europe.
    func csv() -> URL? {
        let head = [String(localized: "Hora"), String(localized: "Estado"), String(localized: "Destinatario"), String(localized: "Dirección"),
                    String(localized: "Motivo"), String(localized: "Recibido por"), String(localized: "Comprobante")]
        let lines = rows.map { r in
            [r.time.map(Fmt.time) ?? "", r.status.label, r.recipient ?? "", r.address, r.reason?.label ?? "", r.proof?.receivedBy ?? "",
             r.proof == nil ? "" : String(localized: "Sí")]
        }
        let text = ([head] + lines).map { $0.map(Self.cell).joined(separator: ";") }.joined(separator: "\r\n")
        return file("csv", Data(("\u{FEFF}" + text + "\r\n").utf8))
    }

    /// Quoted, and never read as a formula: names and notes come from labels.
    static func cell(_ s: String) -> String {
        let safe = s.first.map { "=+-@\t".contains($0) } == true ? "'" + s : s
        return "\"" + safe.replacingOccurrences(of: "\"", with: "\"\"") + "\""
    }

    // MARK: - PDF

    func pdf() -> URL? {
        let page = CGRect(x: 0, y: 0, width: 595, height: 842)  // A4
        let margin: CGFloat = 40
        let width = page.width - margin * 2
        let ink = UIColor(white: 0.1, alpha: 1), gray = UIColor(white: 0.42, alpha: 1)
        func draw(_ s: String, _ rect: CGRect, _ size: CGFloat, _ weight: UIFont.Weight = .regular, _ color: UIColor) -> CGFloat {
            let text = NSAttributedString(string: s, attributes: [.font: UIFont.systemFont(ofSize: size, weight: weight), .foregroundColor: color])
            let h = ceil(text.boundingRect(with: CGSize(width: rect.width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin], context: nil).height)
            text.draw(with: CGRect(x: rect.minX, y: rect.minY, width: rect.width, height: h), options: [.usesLineFragmentOrigin], context: nil)
            return h
        }
        func height(_ s: String, _ w: CGFloat, _ size: CGFloat) -> CGFloat {
            ceil(NSAttributedString(string: s, attributes: [.font: UIFont.systemFont(ofSize: size, weight: .semibold)])
                .boundingRect(with: CGSize(width: w, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin], context: nil).height)
        }
        let data = UIGraphicsPDFRenderer(bounds: page).pdfData { ctx in
            ctx.beginPage()
            var y = margin
            y += draw(String(localized: "Resumen del día"), CGRect(x: margin, y: y, width: width, height: 0), 22, .bold, ink) + 2
            y += draw(title, CGRect(x: margin, y: y, width: width, height: 0), 12, .regular, gray) + 18
            let column = width / CGFloat(totals.count)
            for (i, t) in totals.enumerated() {
                let x = margin + CGFloat(i) * column
                _ = draw(t.1, CGRect(x: x, y: y, width: column - 6, height: 0), 17, .bold, ink)
                _ = draw(t.0, CGRect(x: x, y: y + 22, width: column - 6, height: 0), 9, .regular, gray)
            }
            y += 54
            let statusW: CGFloat = 130, timeW: CGFloat = 50
            let textW = width - statusW - timeW
            for r in rows {
                let first = r.recipient ?? r.address
                let second = [r.recipient == nil ? nil : r.address, r.proof?.receivedBy.map { String(localized: "Recibido por \($0)") }].compactMap { $0 }.joined(separator: " · ")
                let side = [r.status.label, r.reason?.label, r.proof == nil ? nil : String(localized: "Con comprobante")].compactMap { $0 }.joined(separator: "\n")
                let rowH = max(height(first, textW - 10, 11) + (second.isEmpty ? 0 : height(second, textW - 10, 9.5) + 2), height(side, statusW, 9.5)) + 14
                if y + rowH > page.height - margin { ctx.beginPage(); y = margin }
                UIColor(white: 0.88, alpha: 1).setFill()
                UIRectFill(CGRect(x: margin, y: y, width: width, height: 0.5))
                _ = draw(r.time.map(Fmt.time) ?? "—", CGRect(x: margin, y: y + 7, width: timeW, height: 0), 11, .regular, gray)
                let h = draw(first, CGRect(x: margin + timeW, y: y + 7, width: textW - 10, height: 0), 11, .semibold, ink)
                if !second.isEmpty { _ = draw(second, CGRect(x: margin + timeW, y: y + 9 + h, width: textW - 10, height: 0), 9.5, .regular, gray) }
                _ = draw(side, CGRect(x: page.width - margin - statusW, y: y + 7, width: statusW, height: 0), 9.5, .medium, r.status == .failed ? UIColor(red: 0.7, green: 0.15, blue: 0.1, alpha: 1) : ink)
                y += rowH
            }
        }
        return file("pdf", data)
    }
}
