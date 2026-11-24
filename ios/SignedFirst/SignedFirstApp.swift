import SignedLogic
import SwiftUI

enum HomeRoute: Hashable {
  case job(String)
  case jobEdit(id: String?, thenAsk: Bool)
  case ask(jobId: String, prefill: String)
  case card(String)
  case line(orderId: String, lineId: String?)
  case extra(String)
}

enum SettingsRoute: Hashable {
  case rates, book, clause, models, gate, account, wgu, ledger, delete, about
}

enum Cover: Identifiable, Equatable {
  case sign(SigningSession)
  case signed(String)

  var id: String {
    switch self {
    case .sign(let s): "sign-\(s.orderId)"
    case .signed(let id): "signed-\(id)"
    }
  }
}

enum AppTab: Hashable { case home, book, ledger, settings }

/// Where the person is: the tab, each tab's stack, the full screen cover for Sign, and the sheets that open from anywhere.
@MainActor @Observable
final class Navigator {
  var tab: AppTab = .home
  var home: [HomeRoute] = []
  var settings: [SettingsRoute] = []
  var cover: Cover?
  var showGate = false
  var pickJob = false
  var pickJobThen: (String) -> Void = { _ in }
}

@main
struct SignedFirstApp: App {
  @State private var app = AppModel()
  @State private var nav = Navigator()

  init() {
    Fonts.register()
    #if DEBUG
    if let out = Launch.value("-renderIcon") { Icon.render(to: out); exit(0) }
    #endif
    // Navy ink in the bars (paper ink in dark mode), never the system black or grey.
    let ink = UIColor(Tokens.ink)
    let nav = UINavigationBarAppearance()
    nav.configureWithTransparentBackground()
    // The board's titles: Barlow Condensed SemiBold, scaled with the text size like the rest of the page.
    let condensed = { (size: CGFloat, style: UIFont.TextStyle) -> UIFont in
      UIFontMetrics(forTextStyle: style).scaledFont(for: UIFont(name: Fonts.condensed, size: size) ?? .systemFont(ofSize: size, weight: .semibold))
    }
    nav.titleTextAttributes = [.foregroundColor: ink, .font: condensed(20, .headline)]
    nav.largeTitleTextAttributes = [.foregroundColor: ink, .font: condensed(34, .largeTitle)]
    // The board's back arrow in place of the system chevron.
    let back = Sym.image(Tokens.icon.back, size: 22)
    nav.setBackIndicatorImage(back, transitionMaskImage: back)
    UINavigationBar.appearance().standardAppearance = nav
    UINavigationBar.appearance().scrollEdgeAppearance = nav
    let tab = UITabBarAppearance()
    tab.configureWithDefaultBackground()
    for item in [tab.stackedLayoutAppearance, tab.inlineLayoutAppearance, tab.compactInlineLayoutAppearance] {
      item.normal.iconColor = ink
      item.normal.titleTextAttributes = [.foregroundColor: ink]
      item.selected.iconColor = ink
      item.selected.titleTextAttributes = [.foregroundColor: ink]
    }
    let seg = UISegmentedControl.appearance()
    seg.backgroundColor = UIColor(Tokens.ruleWash)
    seg.selectedSegmentTintColor = UIColor(Tokens.copy)
    seg.setTitleTextAttributes([.foregroundColor: ink], for: .normal)
    // The chosen segment is copy yellow in both modes, so its words stay navy.
    seg.setTitleTextAttributes([.foregroundColor: UIColor(Tokens.onCopy)], for: .selected)
    UITabBar.appearance().standardAppearance = tab
    UITabBar.appearance().scrollEdgeAppearance = tab
  }

  var body: some Scene {
    WindowGroup {
      Narrow {
        RootView()
          .environment(app)
          .environment(nav)
          .tint(Tokens.ink)
          .onAppear { app.appOpened() }
          .onOpenURL { GoogleSignInReturn.handle($0) }
      }
    }
  }
}

/// The tour once, then Setup once, then the four tabs. Sign has no bar: it is a full screen cover.
struct RootView: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  @State private var tourShown = false

  /// A tab's words over its icon, the active tab in the filled cut (the board's tab bar).
  private func tabLabel(_ title: String, _ icon: String, _ tab: AppTab) -> some View {
    Label { Text(title) } icon: { Image(uiImage: Sym.image(icon, filled: nav.tab == tab)) }
  }

  var body: some View {
    @Bindable var nav = nav
    Group {
      if app.storeUnreadable {
        // A damaged or locked file: say so and save nothing until it reads (never start empty over it).
        Screen {
          ErrorLine(T("err.load"))
          Button(T("common.tryAgain")) { app.retryLoad() }.buttonStyle(.paper(.primary, full: true)).accessibilityIdentifier("store-retry")
        }
      } else if !app.prefs.tourDone && Launch.screen != "setup" {
        TourScreen()
      } else if app.business == nil {
        SetupScreen(onDone: { nav.showGate = true })
      } else {
        TabView(selection: $nav.tab) {
          NavigationStack(path: $nav.home) {
            HomeScreen().navigationDestination(for: HomeRoute.self) { RouteView(route: $0) }
          }
          .tabItem { tabLabel(T("nav.home"), Tokens.icon.tabHome, AppTab.home) }.tag(AppTab.home)
          NavigationStack { PriceBookScreen() }
            .tabItem { tabLabel(T("nav.priceBook"), Tokens.icon.book, AppTab.book) }.tag(AppTab.book)
          NavigationStack { LedgerScreen() }
            .tabItem { tabLabel(T("nav.ledger"), Tokens.icon.ledger, AppTab.ledger) }.tag(AppTab.ledger)
          NavigationStack(path: $nav.settings) {
            SettingsScreen().navigationDestination(for: SettingsRoute.self) { SettingsRouteView(route: $0) }
          }
          .tabItem { tabLabel(T("nav.settings"), Tokens.icon.tabSettings, AppTab.settings) }.tag(AppTab.settings)
        }
      }
    }
    .background(Tokens.paper)
    .sheet(isPresented: $nav.showGate) { ModelGateScreen(inSheet: true) }
    .sheet(isPresented: $nav.pickJob) { JobPickerSheet() }
    .fullScreenCover(item: $nav.cover) { cover in
      // A cover is its own window, so the 320 point debug width wraps it too.
      Narrow {
        switch cover {
        case .sign(let s): SignFlow(session: s)
        case .signed(let id): SignedScreen(orderId: id)
        }
      }
    }
    // The 18 or older question, once, before the first cloud send on any path (spec B 3.18).
    .alert(T("models.age"), isPresented: Binding(get: { app.asksAge }, set: { _ in })) {
      Button(T("common.yes")) { app.answerAge(true) }
      Button(T("common.no"), role: .cancel) { app.answerAge(false) }
    }
    .onAppear(perform: applyLaunchArguments)
    .task { await app.ai.runQueue() }
  }

  /// Screen runs open a screen directly: `-screen card` and so on (debug builds read the flag).
  private func applyLaunchArguments() {
    #if DEBUG
    guard let id = Launch.screen, app.business != nil || id == "setup" || id == "tour" else { return }
    let job = app.jobs.first
    let drafts = job.map { app.orders(of: $0).filter { $0.status == .draft } } ?? []
    let signed = job.flatMap { app.orders(of: $0).first { $0.status == .signed } }
    let declined = job.flatMap { app.orders(of: $0).first { $0.status == .declined } }
    switch id {
    case "gate": nav.showGate = true
    case "home": break
    case "jobedit": nav.home = [.jobEdit(id: nil, thenAsk: false)]
    case "jobedit-edit": if let job { nav.home = [.jobEdit(id: job.id, thenAsk: false)] }
    case "job": if let job { nav.home = [.job(job.id)] }
    case "ask": if let job { nav.home = [.job(job.id), .ask(jobId: job.id, prefill: "")] }
    case "card": if let job, let d = drafts.first { nav.home = [.job(job.id), .card(d.id)] }
    case "line": if let job, let d = drafts.first, let l = d.lines.first { nav.home = [.job(job.id), .card(d.id), .line(orderId: d.id, lineId: l.id)] }
    case "sign":
      if let d = drafts.first, let o = app.order(d.id) {
        app.approveDetails(o)
        if let s = app.order(d.id).flatMap(app.beginSigning) { nav.cover = .sign(s) }
      }
    case "signed": if let s = signed { nav.cover = .signed(s.id) }
    case "extra": if let job, let s = signed { nav.home = [.job(job.id), .extra(s.id)] }
    case "extra-refused": if let job, let s = declined { nav.home = [.job(job.id), .extra(s.id)] }
    case "card-loading", "card-preview", "card-nosignal":
      if let job {
        let ask = "add two pot lights in the hall, client supplies fixtures, adds one day"
        if id == "card-loading" {
          let raw = Demo.fixtureRaw(app, "model/scope_draft/e1.json") ?? "{}"
          app.fake?.push(.slow(.seconds(120), .answer(raw, source: .onDevice)))
        }
        if let o = app.makeDraft(job: job, ask: ask) {
          app.ai.draft(orderId: o.id)
          nav.home = [.job(job.id), .card(o.id)]
        }
      }
    case "extra-void":
      if let job, let d = drafts.first, let o = app.order(d.id) {
        app.approveDetails(o)
        if let s = app.order(d.id).flatMap(app.beginSigning),
           let signedOrder = try? app.sign(s, name: "Dana Whitfield", strokes: [Stroke(p: [100, 500, 0, 150, 420, 30, 210, 560, 60, 260, 440, 90, 300, 520, 120, 360, 470, 150, 420, 530, 180, 480, 480, 210])]) {
          _ = app.voidOrder(signedOrder, reason: "Client changed the hall")
          nav.home = [.job(job.id), .extra(signedOrder.id)]
        }
      }
    case "book": nav.tab = .book
    case "ledger": nav.tab = .ledger
    case "settings": nav.tab = .settings
    case "rates", "clause", "models", "account", "wgu", "delete", "about":
      nav.tab = .settings
      nav.settings = [SettingsRoute(rawName: id)]
    case "item": nav.tab = .book
    default: break
    }
    #endif
  }
}

extension SettingsRoute {
  init(rawName: String) {
    switch rawName {
    case "rates": self = .rates
    case "clause": self = .clause
    case "models": self = .models
    case "account": self = .account
    case "wgu": self = .wgu
    case "delete": self = .delete
    default: self = .about
    }
  }
}

struct RouteView: View {
  var route: HomeRoute

  var body: some View {
    switch route {
    case .job(let id): JobScreen(jobId: id)
    case .jobEdit(let id, let thenAsk): JobEditScreen(jobId: id, thenAsk: thenAsk)
    case .ask(let jobId, let prefill): AskScreen(jobId: jobId, prefill: prefill)
    case .card(let id): PriceCardScreen(orderId: id)
    case .line(let orderId, let lineId): LineEditScreen(orderId: orderId, lineId: lineId)
    case .extra(let id): SignedExtraScreen(orderId: id)
    }
  }
}

struct SettingsRouteView: View {
  var route: SettingsRoute

  var body: some View {
    switch route {
    case .rates: RatesScreen()
    case .book: PriceBookScreen()
    case .clause: ClauseScreen()
    case .models: ModelsScreen()
    case .gate: ModelGateScreen(inSheet: false)
    case .account: AccountScreen()
    case .wgu: WhatGoesUpScreen()
    case .ledger: LedgerScreen()
    case .delete: DeleteScreen()
    case .about: AboutScreen()
    }
  }
}

/// A debug run can make the app 320 points wide (`-width 320`), the smallest phone layout of spec 3.0, to check the fit.
struct Narrow<Content: View>: View {
  @ViewBuilder var content: Content

  var body: some View {
    #if DEBUG
    if let w = Launch.value("-width").flatMap({ Double($0) }) {
      content.frame(width: w).frame(maxWidth: .infinity).background(Tokens.narrowBackdrop)
    } else { content }
    #else
    content
    #endif
  }
}
