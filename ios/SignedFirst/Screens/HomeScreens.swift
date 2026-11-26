import HybridKit
import SignedLogic
import SwiftUI

// 3.4 Home, 3.5 Job edit, 3.6 Job (the ledger)

extension AppModel {
  func statusWords(_ o: OrderRecord) -> String {
    switch o.status {
    case .draft: return T("job.status.draft")
    case .declined: return T("job.status.declined")
    case .void: return T("job.status.void")
    case .signed:
      guard let s = o.signature else { return T("job.status.signed", ["time": "", "date": ""]) }
      return T("job.status.signed", ["time": Fmt.time(s.signedAtDevice, offsetMinutes: s.signedZoneOffsetMinutes), "date": Fmt.date(s.signedAtDevice)])
    }
  }
}

struct StatusChip: View {
  var order: OrderRecord
  @Environment(AppModel.self) private var app

  var body: some View {
    switch order.status {
    case .draft: Chip(text: app.statusWords(order), style: .copy)
    case .signed: Chip(text: app.statusWords(order), icon: Tokens.icon.done, style: .pencil)
    case .declined: Chip(text: app.statusWords(order), icon: Tokens.icon.refused, style: .refused)
    case .void: Chip(text: app.statusWords(order), style: .wash)
    }
  }
}

struct HomeScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  @State private var pulse = false

  var body: some View {
    let jobs = app.jobs
    ScrollView {
      VStack(alignment: .leading, spacing: Tokens.gap) {
        if case .missing(.modelDownloading) = app.gateState {
          HStack(spacing: Tokens.pad) {
            ProgressView()
            Text(T("home.downloading", ["pct": ""]).replacingOccurrences(of: ", %", with: "").replacingOccurrences(of: ",  %", with: ""))
              .font(Tokens.small).foregroundStyle(Tokens.inkSoft)
          }
        }
        if let name = app.business?.businessName { Text(name).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
        HStack {
          SectionTitle(T("home.jobs"))
          Spacer()
          Button { nav.home.append(.jobEdit(id: nil, thenAsk: false)) } label: { IconLabel(T("home.newJob"), icon: Tokens.icon.add) }
            .buttonStyle(.paper(.text))
        }
        if jobs.isEmpty {
          VStack(spacing: Tokens.gap) {
            BookDrawing()
            Text(T("home.empty")).font(Tokens.title(20)).foregroundStyle(Tokens.ink)
          }
          .frame(maxWidth: .infinity)
          .padding(.vertical, Tokens.edge * 2)
        } else {
          ForEach(jobs) { job in
            Button { nav.home.append(.job(job.id)) } label: { JobRow(job: job) }.buttonStyle(.plain)
          }
        }
      }
      .padding(Tokens.edge)
    }
    .background(Tokens.paper)
    .safeAreaInset(edge: .bottom) {
      Button { newExtra() } label: { IconLabel(T("home.newExtra"), icon: Tokens.icon.add) }
        .buttonStyle(.paper(.primary, full: true))
        .padding(Tokens.edge)
        .background(Tokens.paper)
        .overlay(alignment: .top) { Perforation().padding(.horizontal, Tokens.edge) }
        .overlay {
          if app.prefs.coachCount < 3 && app.business != nil {
            RoundedRectangle(cornerRadius: Tokens.corner + 4).stroke(Tokens.copy, lineWidth: pulse ? 6 : 2)
              .padding(Tokens.edge - 4).allowsHitTesting(false)
              .animation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true), value: pulse)
          }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("pinned-bar")
    }
    .navigationTitle(T("home.title"))
    .toolbar { SyncChipItem() }
    .onAppear {
      pulse = true
      if app.prefs.coachCount < 3, app.business != nil {
        app.prefs.coachCount += 1
        app.savePrefs()
      }
    }
  }

  private func newExtra() {
    let open = app.openJobs()
    switch open.count {
    case 0: nav.home.append(.jobEdit(id: nil, thenAsk: true))
    case 1: nav.home.append(.ask(jobId: open[0].id, prefill: ""))
    default:
      nav.pickJobThen = { id in nav.home.append(.ask(jobId: id, prefill: "")) }
      nav.pickJob = true
    }
  }
}

struct JobRow: View {
  @Environment(AppModel.self) private var app
  var job: JobRecord

  var body: some View {
    let r = app.rollup(for: job)
    PaperCard(top: true) {
      // Side by side while both fit whole; at large text sizes the total goes under the name.
      ViewThatFits(in: .horizontal) {
        HStack(alignment: .top) {
          names
          Spacer(minLength: Tokens.pad)
          total(r)
        }
        VStack(alignment: .leading, spacing: Tokens.space.hair) {
          names
          total(r)
        }
      }
      HStack(alignment: .center) {
        FlowRow {
          if r.signedCount > 0 { Chip(text: T("home.signedCount", ["n": r.signedCount]), icon: Tokens.icon.done, style: .pencil) }
          if r.draftCount > 0 { Chip(text: T("home.draftCount", ["n": r.draftCount]), style: .copy) }
          if job.status == .closed { Chip(text: T("job.closed"), style: .wash) }
        }
        Spacer(minLength: Tokens.pad)
        SymbolIcon(Tokens.icon.open).font(Tokens.small.weight(.semibold)).foregroundStyle(Tokens.inkSoft).accessibilityHidden(true)
      }
    }
  }

  private var names: some View {
    VStack(alignment: .leading, spacing: Tokens.space.hair) {
      Text(job.name).font(Tokens.rowTitle).foregroundStyle(Tokens.ink)
      if let c = job.clientName, !c.isEmpty { Text(c).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
    }
  }

  private func total(_ r: Rollup) -> some View {
    Text(Fmt.delta(r.signedTotalCents, job.currency)).font(Tokens.money(20)).foregroundStyle(Tokens.ink)
      .accessibilityLabel(Spoken.money(r.signedTotalCents, job.currency))
  }
}

struct JobPickerSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  @Environment(\.dismiss) private var dismiss

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      Text(T("home.pickJob")).font(Tokens.title(22))
      ForEach(app.openJobs()) { job in
        Button {
          dismiss()
          nav.pickJobThen(job.id)
        } label: { Text(job.name).frame(maxWidth: .infinity, alignment: .leading) }.buttonStyle(.paper(.secondary, full: true))
      }
      Button(T("home.newJob")) {
        dismiss()
        nav.home.append(.jobEdit(id: nil, thenAsk: true))
      }.buttonStyle(.paper(.primary, full: true))
    }
    .padding(Tokens.edge)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Tokens.paper)
    .presentationDetents([.medium])
  }
}

struct JobEditScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  var jobId: String?
  var thenAsk: Bool
  @State private var name = ""
  @State private var client = ""
  @State private var site = ""
  @State private var contact = ""
  @State private var contract: Int?
  @State private var paste = ""
  @State private var splitting = false
  @State private var notice: String?
  @State private var nameError: String?
  @State private var confirmDelete = false
  @State private var loaded = false
  @State private var span: Span?

  private var existing: JobRecord? { jobId.flatMap(app.job) }

  var body: some View {
    Screen {
      if let job = existing, let b = app.business, b.currency != job.currency { Hint(T("jobEdit.currency", ["currency": job.currency.rawValue])) }
      Field(label: T("jobEdit.name"), text: $name, placeholder: T("jobEdit.namePlaceholder"), limit: 60, error: nameError)
      Field(label: T("jobEdit.client"), text: $client, limit: 80)
      Field(label: T("jobEdit.site"), text: $site, limit: 120)
      Field(label: T("jobEdit.contact"), text: $contact, keyboard: .emailAddress, limit: 80)
      MoneyField(label: T("jobEdit.contract"), cents: $contract, symbol: Fmt.symbol(existing?.currency ?? app.business?.currency ?? .CAD))
      if app.ai.deviceReady {
        PaperCard(wash: true) {
          Field(label: T("jobEdit.paste"), text: $paste, axis: .vertical)
          Button { split() } label: {
            if splitting { HStack { ProgressView(); Text(T("jobEdit.splitting")) } } else { Text(T("jobEdit.split")) }
          }
          .buttonStyle(.paper(.secondary))
          .disabled(splitting || Text_(paste).isEmpty)
        }
      }
      if let notice { ErrorLine(notice) }
      Button(T("common.save")) { save() }.buttonStyle(.paper(.primary, full: true))
      if let job = existing, app.canDelete(job) {
        Button(T("jobEdit.delete")) { confirmDelete = true }.buttonStyle(.paper(.danger, full: true))
      }
    }
    .trackSpan("job_create", $span, on: jobId == nil)
    .navigationTitle(existing == nil ? T("jobEdit.titleNew") : T("jobEdit.title"))
    .navigationBarTitleDisplayMode(.inline)
    .toolbar { SyncChipItem() }
    .confirmationDialog(T("jobEdit.deleteConfirm"), isPresented: $confirmDelete, titleVisibility: .visible) {
      Button(T("common.delete"), role: .destructive) {
        if let job = existing { app.deleteJob(job) }
        nav.home = []
      }
      Button(T("common.keep"), role: .cancel) {}
    }
    .onAppear {
      guard !loaded, let j = existing else { return }
      loaded = true
      name = j.name; client = j.clientName ?? ""; site = j.siteAddress ?? ""; contact = j.clientContact ?? ""; contract = j.contractCents
    }
  }

  private func Text_(_ s: String) -> String { clean(s) }

  private func split() {
    splitting = true
    let line = paste
    Task {
      let result = await app.ai.splitClientLine(line)
      splitting = false
      guard let r = result, !r.nothingFilled else {
        notice = T("jobEdit.nothingFilled")
        try? await Task.sleep(for: .seconds(4))
        notice = nil
        return
      }
      if !r.fields.name.isEmpty { client = r.fields.name }
      if !r.fields.siteAddress.isEmpty { site = r.fields.siteAddress }
      if !r.fields.phone.isEmpty { contact = r.fields.phone } else if !r.fields.email.isEmpty { contact = r.fields.email }
      paste = "" // the pasted line is cleared and never saved
    }
  }

  private func save() {
    guard !clean(name).isEmpty else { nameError = T("jobEdit.nameError"); return }
    nameError = nil
    if var j = existing {
      j.name = String(clean(name).prefix(60))
      j.clientName = clean(client).isEmpty ? nil : clean(client)
      j.siteAddress = clean(site).isEmpty ? nil : clean(site)
      j.clientContact = clean(contact).isEmpty ? nil : clean(contact)
      j.contractCents = contract
      app.saveJob(j)
      if thenAsk { nav.home.removeLast(); nav.home.append(.ask(jobId: j.id, prefill: "")) } else { nav.home.removeLast() }
    } else if let j = app.makeJob(name: name, client: client, site: site, contact: contact, contractCents: contract) {
      span?.end("success")
      nav.home.removeLast()
      nav.home.append(thenAsk ? .ask(jobId: j.id, prefill: "") : .job(j.id))
    }
  }
}

struct JobScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  var jobId: String
  @State private var exporting = false
  @State private var summaryBusy = false
  @State private var shareItems: [URL] = []
  @State private var sharing = false

  var body: some View {
    if let job = app.job(jobId) {
      let orders = app.orders(of: job)
      let r = app.rollup(for: job)
      Screen {
        // The board's job page: who and the contract with the menu, the perforation, then what the job is now.
        PaperCard(top: true) {
          HStack(alignment: .top, spacing: Tokens.gap) {
            VStack(alignment: .leading, spacing: Tokens.space.hair) {
              if let c = job.clientName, !c.isEmpty { Text(c).font(Tokens.rowTitle).foregroundStyle(Tokens.ink) }
              if let cents = job.contractCents {
                Text(T("job.contract", ["money": Fmt.money(cents, job.currency)])).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
              }
            }
            Spacer(minLength: 0)
            jobMenu(job)
          }
          Perforation().padding(.horizontal, -Tokens.edge)
          if job.contractCents != nil {
            // "Now {money}" with the amount large on its own line; the words are the same string, split at the amount.
            Text(T("job.now", ["money": ""]).trimmingCharacters(in: .whitespaces)).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            Text(Fmt.money(app.jobNowCents(job), job.currency)).font(Tokens.big).foregroundStyle(Tokens.ink)
              .accessibilityLabel(T("job.now", ["money": Spoken.money(app.jobNowCents(job), job.currency)]))
          } else {
            Text(T("job.signedExtras")).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            Text(Fmt.delta(r.signedTotalCents, job.currency)).font(Tokens.big).foregroundStyle(Tokens.ink)
          }
          if r.signedCount > 0 {
            Text(T(r.signedCount == 1 ? "job.summaryLineOne" : "job.summaryLine",
                   ["delta": Fmt.delta(r.signedTotalCents, job.currency), "days": Fmt.daysDelta(r.signedDays), "n": r.signedCount]))
              .font(Tokens.small).foregroundStyle(Tokens.inkSoft)
          }
          // One filled button; the other two share a row and wrap at large text.
          Button { nav.home.append(.ask(jobId: job.id, prefill: "")) } label: { IconLabel(T("job.newExtra"), icon: Tokens.icon.add) }
            .buttonStyle(.paper(.primary, full: true))
          WrapRow {
            Button { runSummary(job) } label: {
              if summaryBusy { ProgressView() } else { Text(T("job.jobSummary")) }
            }.buttonStyle(.paper(.secondary, full: true)).disabled(r.signedCount < 1 || summaryBusy)
            Button { exporting = true } label: { IconLabel(T("job.export"), icon: Tokens.icon.share) }.buttonStyle(.paper(.secondary, full: true))
          }
        }
        if let s = job.summary {
          PaperCard(wash: true) {
            HStack { SourceChip(source: s.source == .APP ? .byApp : s.source == .IN_CLOUD ? .inCloud : .onDevice, unknown: s.source == .UNKNOWN, facts: nil); Spacer() }
            Text(s.text).font(Tokens.body).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true)
            FlowRow {
              Button(T("common.copy")) { UIPasteboard.general.string = s.text }.buttonStyle(.paper(.secondary))
              Button(T("job.writeAgain")) { runSummary(job) }.buttonStyle(.paper(.secondary))
            }
          }
        }
        if orders.isEmpty {
          Text(T("job.empty")).font(Tokens.body).foregroundStyle(Tokens.inkSoft)
        }
        // The change orders sit in one card, a rule between them.
        if !orders.isEmpty {
          RowCard(orders) { o in
            Button { open(o) } label: { OrderRow(order: o) }.buttonStyle(.plain)
          }
        }
      }
      .navigationTitle(job.name)
      .navigationBarTitleDisplayMode(.inline)
      // The What goes up sheet the job summary waits on; closing it sends nothing.
      .sheet(item: Binding(get: { app.previewAsk }, set: { if $0 == nil { app.previewAsk?.answer(.cancel) } })) { ask in
        PreviewSheet(envelope: ask.envelope, askText: ask.words, hasDevice: app.ai.deviceReady, feature: ask.feature,
                     onSend: { edited, always in ask.answer(.send(edited: edited, always: always)) },
                     onDevice: { ask.answer(.device) },
                     onHand: { ask.answer(.hand) })
      }
      .toolbar {
        SyncChipItem()
      }
      .sheet(isPresented: $exporting) { ExportSheet(job: job) }
    } else {
      Screen { ErrorLine(T("job.error")) }
    }
  }

  /// The job's menu, in the job card as the board draws it: an outlined 44 point square.
  private func jobMenu(_ job: JobRecord) -> some View {
    Menu {
      Button(T("job.editJob")) { nav.home.append(.jobEdit(id: job.id, thenAsk: false)) }
      if job.status == .closed {
        Button(T("job.reopen")) { var j = job; j.status = .open; app.saveJob(j) }
      } else {
        Button(T("job.close")) { var j = job; j.status = .closed; app.saveJob(j) }
      }
    } label: { IconSquare(icon: Tokens.icon.more) }
      .accessibilityLabel("More")
  }

  private func open(_ o: OrderRecord) {
    nav.home.append(o.status == .draft ? .card(o.id) : .extra(o.id))
  }

  private func runSummary(_ job: JobRecord) {
    summaryBusy = true
    Task {
      await app.ai.writeJobSummary(job)
      summaryBusy = false
    }
  }
}

struct OrderRow: View {
  @Environment(AppModel.self) private var app
  var order: OrderRecord

  var body: some View {
    let showPrice = !order.hasBlankQuantity && (order.totals.complete || order.status != .draft)
    VStack(alignment: .leading, spacing: Tokens.space.chipGap) {
      HStack(alignment: .top) {
        Text(app.title(order)).font(Tokens.rowTitle).foregroundStyle(Tokens.ink)
        Spacer(minLength: Tokens.pad)
        Text(showPrice ? Fmt.delta(order.totals.totalCents, order.rates.currency) : T("card.totalNotReady"))
          .font(Tokens.money(18)).foregroundStyle(Tokens.ink)
          .accessibilityLabel(showPrice ? Spoken.money(order.totals.totalCents, order.rates.currency) : T("card.totalNotReady"))
      }
      StatusChip(order: order)
      if let first = order.lines.first { Text(Fmt.workWithUncountedMaterials(first)).font(Tokens.small).foregroundStyle(Tokens.inkSoft).lineLimit(2) }
    }
    .padding(.horizontal, Tokens.edge)
    .padding(.vertical, Tokens.size.cardY)
    .frame(maxWidth: .infinity, alignment: .leading)
    .contentShape(Rectangle())
  }
}

struct ExportSheet: View {
  @Environment(AppModel.self) private var app
  @Environment(\.dismiss) private var dismiss
  var job: JobRecord
  @State private var items: [URL] = []
  @State private var share = false

  var body: some View {
    VStack(alignment: .leading, spacing: Tokens.gap) {
      Text(T("job.export")).font(Tokens.title(22))
      Button(T("job.exportPdf")) { make(pdf: true) }.buttonStyle(.paper(.primary, full: true))
      Button(T("job.exportCsv")) { make(pdf: false) }.buttonStyle(.paper(.secondary, full: true))
      Button(T("common.cancel")) { dismiss() }.buttonStyle(.paper(.secondary, full: true)).accessibilityIdentifier("export-cancel")
    }
    .padding(Tokens.edge)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(Tokens.paper)
    .presentationDetents([.height(280)])
    .sheet(isPresented: $share) { ShareSheet(items: items) }
  }

  private func make(pdf: Bool) {
    guard let url = app.exportLedger(job, pdf: pdf) else { app.lastError = "Could not make the file."; return }
    items = [url]
    share = true
  }
}
