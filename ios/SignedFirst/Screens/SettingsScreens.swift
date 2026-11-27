import HybridKit
import SignedLogic
import SwiftUI

// 3.17 Settings, 3.18 Models, 3.19 Account, 3.20 What goes up, 3.21 Ledger, 3.22 Delete my data, 3.23 About

struct SettingsScreen: View {
  @Environment(\.dynamicTypeSize) private var textSize

  var body: some View {
    Screen {
      link(.rates, "settings.rates", Tokens.icon.rates)
      link(.book, "settings.book", Tokens.icon.book)
      link(.clause, "settings.clause", Tokens.icon.clause)
      link(.models, "settings.models", Tokens.icon.model)
      link(.account, "settings.account", Tokens.icon.account)
      link(.wgu, "settings.whatGoesUp", Tokens.icon.goesUp)
      link(.ledger, "settings.ledger", Tokens.icon.ledger)
      link(.delete, "settings.delete", Tokens.icon.delete)
      link(.about, "settings.about", Tokens.icon.about)
      // The policy page the web build makes from PRIVACY.md, opened in the browser (as Android).
      if let url = Privacy.url {
        Link(destination: url) { row(T("settings.privacy"), Tokens.icon.privacy) }
          .buttonStyle(.plain)
          .accessibilityIdentifier("more.link.\(Tokens.icon.privacy)")
      }
    }
    .navigationTitle(T("settings.title"))
    .toolbar { SyncChipItem() }
  }

  private func link(_ r: SettingsRoute, _ key: String, _ icon: String) -> some View {
    NavigationLink(value: r) { row(T(key), icon) }
      .buttonStyle(.plain)
      .accessibilityIdentifier("more.link.\(icon)")
  }

  private func row(_ title: String, _ icon: String) -> some View {
    // A title can take one line per word, with room to shrink a word that is wider than the row.
    let words = Text(title).font(Tokens.body).foregroundStyle(Tokens.ink)
      .lineLimit(title.split(whereSeparator: \.isWhitespace).count).minimumScaleFactor(Tokens.wholeWordScale)
    let arrow = SymbolIcon(Tokens.icon.next).font(.footnote).foregroundStyle(Tokens.inkSoft)
    return Group {
      if textSize.isAccessibilitySize {
        VStack(alignment: .leading, spacing: Tokens.space.hair) {
          HStack {
            SymbolIcon(icon).foregroundStyle(Tokens.ink)
            Spacer()
            arrow
          }
          words.frame(maxWidth: .infinity, alignment: .leading)
        }
      } else {
        HStack(spacing: Tokens.gap) {
          SymbolIcon(icon).frame(width: Tokens.size.settingsIcon).foregroundStyle(Tokens.ink)
          words
          Spacer()
          arrow
        }
      }
    }
    .padding(Tokens.gap)
    .frame(minHeight: Tokens.touch)
    .background(Tokens.sheet)
    .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.rule, lineWidth: Tokens.line.rule))
  }
}

struct ModelsScreen: View {
  @Environment(AppModel.self) private var app
  @State private var asking = false
  @State private var checking = false
  @State private var notice: String?

  var body: some View {
    let state = app.gateState
    let list = app.config.modelList("cloud_model_list")
    let region = (Locale.current.region?.identifier ?? "").lowercased()
    let regionOn = app.rules.cloudRegions.contains(region)
    Screen {
      PaperCard {
        HStack {
          VStack(alignment: .leading, spacing: Tokens.space.hair) {
            Text(T("models.device")).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            Text(stateWords(state)).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
          }
          Spacer()
          NavigationLink(T("models.open"), value: SettingsRoute.gate).buttonStyle(.paper(.secondary))
        }
        Text(T("models.cloud", ["model": app.config.string("cloud_model_primary") ?? list.first ?? ""])).font(Tokens.body).foregroundStyle(Tokens.ink)
        Text(T("models.reader", ["model": app.config.string("second_reader_model") ?? ""])).font(Tokens.body).foregroundStyle(Tokens.ink)
        Text(T("models.busy", ["models": list.dropFirst().joined(separator: ", ")])).font(Tokens.body).foregroundStyle(Tokens.ink)
        Text(T("models.region", ["state": regionOn ? T("models.on") : T("models.off")])).font(Tokens.body).foregroundStyle(Tokens.ink)
        if app.cloudQuotaSpent { Chip(text: T("models.today"), style: .copy) }
      }
      cloudStatus
      Toggle(T("models.switch"), isOn: Binding(get: { app.prefs.useCloud }, set: { setCloud($0) })).tint(Tokens.pencil).frame(minHeight: Tokens.touch)
      if !app.cloudFetched { Hint(T("models.builtIn")) }
      standingSection
      if let at = app.prefs.lastRemoteConfigFetch { Hint(T("models.fetched", ["time": Fmt.time(at, offsetMinutes: TimeZone.current.secondsFromGMT() / 60)])) }
      Button(T("models.checkNow")) {
        checking = true
        notice = nil
        Task {
          notice = await app.checkModels()
          checking = false
        }
      }.buttonStyle(.paper(.secondary, full: true)).disabled(checking)
      if let notice { Hint(T(notice)) }
    }
    .navigationTitle(T("settings.models"))
    .navigationBarTitleDisplayMode(.inline)
    .toolbar { SyncChipItem() }
    .alert(T("models.age"), isPresented: $asking) {
      Button(T("common.yes")) { app.saveAdult(true) }
      Button(T("common.no"), role: .cancel) { app.saveAdult(false) }
    }
  }

  /// Each standing yes with its off switch (spec line 3803). No section when there is none.
  @ViewBuilder private var standingSection: some View {
    let yeses = app.ai.standingYeses()
    if !yeses.isEmpty {
      PaperCard {
        Text(T("models.standing")).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
        ForEach(yeses, id: \.self) { f in
          Toggle(T(Self.featureTitle[f] ?? "feature.draft"), isOn: Binding(get: { true }, set: { if !$0 { app.ai.takeBackConsent(f) } }))
            .tint(Tokens.pencil).frame(minHeight: Tokens.touch)
        }
      }
    }
  }

  static let featureTitle: [Feature: String] = [.scopeDraft: "feature.draft", .secondReader: "feature.second_reader", .clauseCards: "feature.clause", .jobSummary: "feature.job_summary"]

  @ViewBuilder private var cloudStatus: some View {
    let region = (Locale.current.region?.identifier ?? "").lowercased()
    if !app.prefs.useCloud { Chip(text: T("cloud.offByUser"), style: .outline) }
    else if !app.rules.cloudRegions.contains(region) && app.cloudFetched { Chip(text: T("cloud.region"), style: .outline) }
    else if app.cloudQuotaSpent { Chip(text: T("cloud.quota"), style: .copy) }
  }

  private func stateWords(_ s: ModelGate.State) -> String {
    switch s {
    case .ready: T("models.state.ready")
    case .missing(.modelDownloading): T("models.state.downloading")
    default: T("models.state.missing")
    }
  }

  private func setCloud(_ on: Bool) {
    if on && app.prefs.adultConfirmed != true { asking = true; return }
    app.setCloud(on)
  }
}

struct AccountScreen: View {
  static let titleKey = "account.title"
  @Environment(AppModel.self) private var app
  @State private var line: String?
  @State private var linking = false
  @State private var blocked = false
  @State private var confirmRemove = false
  @State private var sharing = false
  @State private var exportURL: [URL] = []

  @State private var asking: Int?
  @State private var used = false

  private var unsynced: Int { app.unsyncedSigned }

  var body: some View {
    Screen {
      if let email = app.linkedEmail {
        PaperCard {
          Text(T("account.linkedTo")).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
          Text(email).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
        }
        Button(T("account.signOut")) { signOut() }.buttonStyle(.paper(.secondary, full: true))
      } else {
        PaperCard { Text(T("account.anon")).font(Tokens.body).foregroundStyle(Tokens.ink) }
        Button { link() } label: {
          if linking { HStack { ProgressView().tint(Tokens.inkSoft); Text(T("account.linking")) } } else { Text(T("account.link")) }
        }.buttonStyle(.paper(.primary, full: true)).disabled(!app.online || linking)
        // Signal is outside the app, so there is no place to open: the line names it right under the button.
        if !app.online && !linking { GreyReason(words: T("account.noSignal"), id: "link-fix", onTap: nil) }
        if let line { ErrorLine(T(line)) }
      }
    }
    .navigationTitle(T(Self.titleKey))
    .navigationBarTitleDisplayMode(.inline)
    .toolbar { SyncChipItem() }
    // Web more.tsx: that Google account already has its own jobs; this device keeps its own sign in.
    .sheet(isPresented: $used) {
      VStack(alignment: .leading, spacing: Tokens.gap) {
        Text(T("account.used")).font(Tokens.title(22)).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true)
        Button(T("common.ok")) { used = false }.buttonStyle(.paper(.primary, full: true)).accessibilityIdentifier("account-used-ok")
      }
      .padding(Tokens.edge).frame(maxWidth: .infinity, alignment: .leading).background(Tokens.paper).presentationDetents([.medium])
      .accessibilityIdentifier("account-used")
    }
    .sheet(isPresented: $blocked) {
      VStack(alignment: .leading, spacing: Tokens.gap) {
        Text(T("account.unsyncedSigned", ["n": unsynced])).font(Tokens.title(22)).foregroundStyle(Tokens.ink)
        Button(T("account.exportSaved")) { export() }.buttonStyle(.paper(.primary, full: true))
        Button(T("common.stay")) { blocked = false }.buttonStyle(.paper(.secondary, full: true))
        Button(T("account.removeLocal")) { confirmRemove = true }.buttonStyle(.paper(.danger, full: true))
      }
      .padding(Tokens.edge).frame(maxWidth: .infinity, alignment: .leading).background(Tokens.paper).presentationDetents([.medium])
    }
    .confirmationDialog(T("account.removeConfirm"), isPresented: $confirmRemove, titleVisibility: .visible) {
      Button(T("account.removeLocal"), role: .destructive) { Task { await app.deleteMyData() }; blocked = false }
      Button(T("common.stay"), role: .cancel) {}
    }
    .sheet(isPresented: $sharing) { ShareSheet(items: exportURL) }
    .confirmationDialog(T("account.unsynced", ["n": asking ?? 0]), isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } }), titleVisibility: .visible) {
      Button(T("account.signOut")) { asking = nil; app.linkedEmail = nil }
      Button(T("common.stay"), role: .cancel) { asking = nil }
    }
  }

  private func link() {
    linking = true
    line = nil
    Task {
      let r = await app.linkGoogle()
      linking = false
      used = r == .inUse
      line = r.lineKey
    }
  }

  private func signOut() {
    switch app.signOutAsk() {
    case .signed: blocked = true
    case let .changes(n): asking = n
    case .none: app.linkedEmail = nil
    }
  }

  private func export() {
    guard let url = app.exportRecords() else { return }
    exportURL = [url]
    sharing = true
  }
}

struct WhatGoesUpScreen: View {
  @Environment(AppModel.self) private var app
  @State private var tab = 0
  @State private var open: SentRequest?
  @State private var editing: QueuedRequest?
  @State private var editedWords = ""
  @State private var editFailed = false

  var body: some View {
    Screen {
      Hint(T("wgu.header"))
      Picker("", selection: $tab) {
        Text(T("wgu.tab.requests")).tag(0)
        Text(T("wgu.tab.sync")).tag(1)
      }.pickerStyle(.segmented).accessibilityLabel(T("wgu.title"))
      if tab == 0 { requests } else { sync }
    }
    .navigationTitle(T("wgu.title"))
    .logView("what_goes_up_view")
    .navigationBarTitleDisplayMode(.inline)
    .toolbar { SyncChipItem() }
    .sheet(item: $open) { s in
      ScrollView {
        VStack(alignment: .leading, spacing: Tokens.gap) {
          Text(featureName(s.feature)).font(Tokens.title(22))
          Text(s.text).font(.system(.footnote, design: .monospaced)).foregroundStyle(Tokens.ink)
        }.padding(Tokens.edge).frame(maxWidth: .infinity, alignment: .leading)
      }.background(Tokens.paper)
    }
    .sheet(item: $editing) { request in
      NavigationStack {
        Screen {
          Field(label: T("preview.words"), text: $editedWords,
                limit: request.envelope.feature == .clause_cards ? 6000 : 700, axis: .vertical)
          if editFailed { ErrorLine(T("wgu.editUnavailable")) }
          Button(T("common.save")) {
            if app.ai.editQueued(request.id, words: editedWords) { editing = nil }
            else { editFailed = true }
          }.buttonStyle(.paper(.primary, full: true)).disabled(clean(editedWords).isEmpty || editFailed)
          Button(T("common.cancel")) { editing = nil }.buttonStyle(.paper(.secondary, full: true))
        }
        .navigationTitle(T("preview.edit"))
        .navigationBarTitleDisplayMode(.inline)
      }
    }
  }

  private func featureName(_ id: String) -> String {
    switch id {
    case "scope_draft": T("feature.draft")
    case "client_line": T("feature.client_line")
    case "client_summary": T("feature.client_note")
    case "second_reader": T("feature.second_reader")
    case "clause_cards": T("feature.clause")
    default: T("feature.job_summary")
    }
  }

  @ViewBuilder private var requests: some View {
    let waiting = app.queued.filter { $0.state != .done && $0.state != .removed }
    if waiting.isEmpty && app.sent.isEmpty { Text(T("wgu.empty")).font(Tokens.body).foregroundStyle(Tokens.inkSoft) }
    if !waiting.isEmpty {
      SectionTitle(T("wgu.waiting"))
      ForEach(waiting) { q in
        PaperCard {
          HStack { Text(featureName(q.feature)).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink); Spacer(); Chip(text: stateWords(q.state), style: .copy) }
          Text(q.envelope.instructions + q.envelope.input).font(.system(.caption, design: .monospaced)).foregroundStyle(Tokens.inkSoft).lineLimit(6)
          Text(T("preview.bytes", ["n": q.envelope.bytes])).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
          FlowRow {
            if let words = app.ai.queuedWords(q) {
              Button(T("preview.edit")) {
                editedWords = words
                editFailed = false
                editing = q
              }.buttonStyle(.paper(.secondary))
            }
            Button(T("common.remove")) { app.removeQueued(q.id) }.buttonStyle(.paper(.secondary))
          }
          Hint(T("wgu.openApp"))
        }
      }
    }
    if !app.sent.isEmpty {
      SectionTitle(T("wgu.sent"))
      ForEach(app.sent.reversed()) { s in
        Button { open = s } label: {
          PaperCard {
            HStack { Text(featureName(s.feature)).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink); Spacer(); Text(s.result).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
            Text("\(s.at.formatted(date: .omitted, time: .shortened)), \(T("preview.bytes", ["n": s.bytes]))\(s.model.map { ", \($0)" } ?? "")")
              .font(Tokens.small).foregroundStyle(Tokens.inkSoft)
          }
        }.buttonStyle(.plain)
      }
    }
  }

  private func stateWords(_ s: QueuedRequest.State) -> String {
    switch s {
    case .review: T("wgu.state.review")
    case .signal: T("wgu.state.signal")
    case .running: T("wgu.state.running")
    case .cloud: T("wgu.state.cloud")
    case .retry: T("wgu.state.retry", ["time": ""])
    case .done: T("wgu.state.done")
    case .removed: T("wgu.state.removed")
    case .blocked: T("wgu.state.blocked")
    case .failed: T("wgu.state.failed")
    }
  }

  @ViewBuilder private var sync: some View {
    PaperCard {
      ForEach(["wgu.sync.jobs", "wgu.sync.client", "wgu.sync.signed", "wgu.sync.book"], id: \.self) { k in
        IconLabel(T(k), icon: Tokens.icon.syncing).font(Tokens.body).foregroundStyle(Tokens.ink)
      }
    }
    PaperCard(wash: true) {
      IconLabel(T("wgu.sync.local"), icon: Tokens.icon.thisPhone).font(Tokens.body).foregroundStyle(Tokens.ink)
      let n = app.journal.filter { $0.state == .local || $0.state == .pending }.count
      IconLabel("\(T("wgu.sync.pending")): \(n)", icon: Tokens.icon.waiting).font(Tokens.body).foregroundStyle(Tokens.ink)
    }
  }
}

struct LedgerScreen: View {
  @Environment(AppModel.self) private var app
  @State private var counts: [String: LedgerCounts] = [:]
  @State private var entries: [LedgerEntry] = []
  @State private var counting = true
  @State private var showRuns: String?
  @Environment(\.dynamicTypeSize) private var textSize
  private static let columns = ["ledger.col.device", "ledger.col.cloud", "ledger.col.app", "ledger.col.waiting"]

  private let rows: [(feature: String, name: String, mode: String)] = [
    ("client_line", "feature.client_line", "ledger.mode.client_line"),
    ("scope_draft", "feature.draft", "ledger.mode.draft"),
    ("client_summary", "feature.client_note", "ledger.mode.client_note"),
    ("second_reader", "feature.second_reader", "ledger.mode.second_reader"),
    ("clause_cards", "feature.clause", "ledger.mode.clause"),
    ("job_summary", "feature.job_summary", "ledger.mode.job_summary"),
  ]

  var body: some View {
    let any = !entries.isEmpty
    Screen {
      if counting { Hint(T("ledger.counting")) }
      if !any && !counting { Text(T("ledger.empty")).font(Tokens.body).foregroundStyle(Tokens.inkSoft) }
      PaperCard {
        // At the accessibility text sizes four columns do not fit the phone: each row lists its counts by name instead.
        if !textSize.isAccessibilitySize {
          HStack(spacing: Tokens.space.tight) {
            Text("").frame(maxWidth: .infinity, alignment: .leading)
            ForEach(Self.columns, id: \.self) { k in
              Text(T(k)).font(Tokens.font.ledgerHead).foregroundStyle(Tokens.inkSoft).frame(width: Tokens.size.ledgerColumn).multilineTextAlignment(.center)
            }
          }
        }
        ForEach(rows, id: \.feature) { r in
          let c = counts[r.feature] ?? LedgerCounts()
          Button { showRuns = r.feature } label: {
            VStack(alignment: .leading, spacing: Tokens.space.hair) {
              if textSize.isAccessibilitySize {
                Text(T(r.name)).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink)
                ForEach(Array(zip(Self.columns, [c.device, c.cloud, c.app, c.waiting])), id: \.0) { k, n in
                  Text("\(T(k)): \(n)").font(Tokens.body).foregroundStyle(Tokens.ink)
                }
              } else {
                HStack(spacing: Tokens.space.tight) {
                  Text(T(r.name)).font(Tokens.body.weight(.semibold)).foregroundStyle(Tokens.ink).frame(maxWidth: .infinity, alignment: .leading)
                  ForEach([c.device, c.cloud, c.app, c.waiting], id: \.self) { _ in EmptyView() }
                  num(c.device); num(c.cloud); num(c.app); num(c.waiting)
                }
              }
              Text(T(r.mode)).font(Tokens.small).foregroundStyle(Tokens.inkSoft).multilineTextAlignment(.leading)
            }
          }.buttonStyle(.plain).frame(minHeight: Tokens.touch)
          Rectangle().fill(Tokens.ruleWash).frame(height: Tokens.size.divider)
        }
      }
      let failed = counts.values.reduce(0) { $0 + $1.rejected }
      Text(T("ledger.leftOut", ["n": leftOut])).font(Tokens.body).foregroundStyle(Tokens.ink)
      Text(T("ledger.failed", ["n": failed])).font(Tokens.body).foregroundStyle(Tokens.ink)
    }
    .navigationTitle(T("ledger.title"))
    .logView("ledger_view")
    .toolbar { SyncChipItem() }
    .task { await load() }
    .sheet(item: Binding(get: { showRuns.map { RunsKey(id: $0) } }, set: { showRuns = $0?.id })) { k in
      let list = Array(entries.filter { $0.feature == k.id }.suffix(20).reversed())
      ScrollView {
        VStack(alignment: .leading, spacing: Tokens.pad) {
          if list.isEmpty { Hint(T("ledger.featureEmpty")) }
          ForEach(Array(list.enumerated()), id: \.offset) { _, e in
            PaperCard {
              Text("\(e.at.formatted(date: .omitted, time: .standard)), \(sourceWords(e.source)), \(e.modelName ?? "-")").font(Tokens.small).foregroundStyle(Tokens.ink)
              Text("\(e.milliseconds) ms, \(e.ok ? T("common.yes") : T("common.no"))").font(Tokens.small).foregroundStyle(Tokens.inkSoft)
            }
          }
        }.padding(Tokens.edge)
      }.background(Tokens.paper)
    }
  }

  struct RunsKey: Identifiable { var id: String }

  private var leftOut: Int {
    app.orders.reduce(0) { $0 + ($1.droppedLines?.count ?? 0) + ($1.secondReader?.dropped ?? 0) }
  }

  private func sourceWords(_ s: AnswerSource?) -> String {
    switch s {
    case .onDevice: T("chip.onDevice")
    case .inCloud: T("chip.inCloud")
    case .byApp: T("chip.byApp")
    case nil: T("common.no")
    }
  }

  private func num(_ n: Int) -> some View {
    Text("\(n)").font(Tokens.font.ledgerCount).foregroundStyle(Tokens.ink).frame(width: Tokens.size.ledgerColumn)
  }

  private func load() async {
    let waiting = Dictionary(grouping: app.queued.filter { $0.state != .done && $0.state != .removed }, by: \.feature).mapValues(\.count)
    counts = await app.ai.ledger.counts(waiting: waiting)
    entries = await app.ledgerStore.entries()
    counting = false
  }
}

struct DeleteScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  @State private var second = false
  @State private var deleting = false
  @State private var paused = false

  var body: some View {
    Screen {
      PaperCard(wash: true) { Text(T("delete.body")).font(Tokens.body).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true) }
      if !app.online { ErrorLine(T("delete.noSignal")) }
      if paused { ErrorLine(T("delete.paused")) }
      if deleting { HStack { ProgressView(); Text(T("delete.deleting", ["n": app.jobs.count + app.orders.count + app.book.count])).font(Tokens.body) } }
      Button(T(paused ? "delete.retry" : "delete.go")) {
        second = true
        app.log("delete_data_start")
      }.buttonStyle(.paper(.danger, full: true)).disabled(!app.online || deleting)
      Button(T("delete.keep")) { nav.settings = [] }.buttonStyle(.paper(.secondary, full: true))
    }
    .navigationTitle(T("delete.title"))
    .navigationBarTitleDisplayMode(.inline)
    .toolbar { SyncChipItem() }
    .confirmationDialog(T("delete.confirm"), isPresented: $second, titleVisibility: .visible) {
      Button(T("delete.go"), role: .destructive) {
        deleting = true
        Task {
          let done = await app.deleteEverywhere()
          deleting = false
          paused = !done
          if done {
            nav.settings = []
            nav.home = []
            nav.tab = .home
          }
        }
      }
      Button(T("delete.keep"), role: .cancel) {}
    }
  }
}

struct AboutScreen: View {
  @Environment(AppModel.self) private var app

  private var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0.1" }

  private var events: [String] { app.events.names.sorted() }

  var body: some View {
    Screen {
      Text(T("about.version", ["v": version])).font(Tokens.title(22)).foregroundStyle(Tokens.ink)
      SectionTitle(T("about.notes"))
      ForEach(1...9, id: \.self) { n in
        PaperCard { Text(T("about.note\(n)")).font(Tokens.body).foregroundStyle(Tokens.ink).fixedSize(horizontal: false, vertical: true) }
      }
      SectionTitle(T("about.counts"))
      Hint(T("about.eventCount", ["n": app.telemetry.ring.count]))
      Text(events.joined(separator: ", ")).font(.system(.caption, design: .monospaced)).foregroundStyle(Tokens.inkSoft).fixedSize(horizontal: false, vertical: true)
      SectionTitle(T("about.licences"))
      Text(T("about.licence.app")).font(Tokens.body).foregroundStyle(Tokens.ink)
      Text(T("about.licence.font")).font(Tokens.body).foregroundStyle(Tokens.ink)
    }
    .navigationTitle(T("about.title"))
    .navigationBarTitleDisplayMode(.inline)
  }
}
