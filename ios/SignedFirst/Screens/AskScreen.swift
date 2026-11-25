import HybridKit
import SignedLogic
import SwiftUI

// 3.7 Ask

struct AskScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  @Environment(\.dynamicTypeSize) private var textSize
  var jobId: String
  var prefill: String
  @State private var text = ""
  @State private var showExamples = false
  @State private var pointed = false
  @State private var span: Span?
  @FocusState private var focused: Bool

  private var ready: Bool { clean(text).count >= 8 }

  /// What the greyed Draft the extra still needs: the words come first, so the person knows what to type.
  private var need: String? {
    if ready { return nil }
    return clean(text).isEmpty
      ? "Say what the client asked for first." // words-ok: no key
      : "Add a few more words first." // words-ok: no key
  }

  var body: some View {
    let job = app.job(jobId)
    Screen {
      if let job { Text(job.name).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
      TextField(T("ask.placeholder"), text: $text, prompt: Text(T("ask.placeholder")).foregroundStyle(Tokens.hint), axis: .vertical)
        .lineLimit(5...10)
        .focused($focused)
        .font(Tokens.body)
        .foregroundStyle(Tokens.ink)
        .tint(Tokens.ink)
        .padding(Tokens.pad)
        .frame(minHeight: Tokens.size.textBox, alignment: .topLeading)
        .background(Tokens.field)
        .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.inkSoft, lineWidth: Tokens.line.rule))
        .needOutline(pointed ? need.map { NeedMark(id: "ask-text-needed", words: $0) } : nil)
        .onChange(of: text) { _, new in if new.count > 600 { text = String(new.prefix(600)) } }
        .onChange(of: ready) { _, now in if now { pointed = false } }
        .accessibilityLabel(T("ask.placeholder"))
      HStack {
        Hint(T("ask.hint"))
        Spacer(minLength: Tokens.pad)
        Text(T("ask.counter", ["n": text.count])).font(Tokens.small).foregroundStyle(Tokens.inkSoft)
      }
      if showExamples {
        VStack(alignment: .leading, spacing: Tokens.pad) {
          ForEach([T("ask.example1"), T("ask.example2")], id: \.self) { ex in
            Button { text = ex } label: { Text(ex).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading) }
              .buttonStyle(.paper(.secondary, full: true))
          }
        }
      }
      Button(T("ask.byHand")) { byHand() }.buttonStyle(.paper(.text, full: true))
    }
    .safeAreaInset(edge: .bottom) {
      draftBar.accessibilityElement(children: .contain).accessibilityIdentifier("pinned-bar")
    }
    .trackSpan("extra", $span)
    .navigationTitle(T("ask.title"))
    .navigationBarTitleDisplayMode(.inline)
    .toolbar { SyncChipItem() }
    .onAppear {
      if text.isEmpty { text = prefill }
      // At the largest text the keyboard and the pinned bar would leave a sliver of the page: the keyboard waits for a tap.
      focused = !textSize.isAccessibilitySize
      if app.prefs.exampleCount < 3 {
        showExamples = true
        app.prefs.exampleCount += 1
        app.savePrefs()
      }
    }
  }

  /// Draft the extra, pinned above the keyboard and the tab bar so the button and the reason it is greyed stay in view.
  private var draftBar: some View {
    VStack(alignment: .leading, spacing: Tokens.pad) {
      Button(T("ask.draft")) { draft() }.buttonStyle(.paper(.primary, full: true)).disabled(!ready)
        .accessibilityIdentifier("ask-draft")
        .greyTap(need == nil ? nil : { point() })
      if let need { GreyReason(words: need, id: "ask-fix", onTap: { point() }) }
    }
    .padding(.horizontal, Tokens.edge)
    .padding(.vertical, Tokens.pad)
    .background(Tokens.paper)
    .overlay(alignment: .top) { Rectangle().fill(Tokens.rule).frame(height: Tokens.line.hair) }
  }

  /// Opens the place the greyed button needs: the box, with the keyboard up and an outline.
  private func point() {
    pointed = true
    focused = true
  }

  private func draft() {
    guard let job = app.job(jobId), let o = app.makeDraft(job: job, ask: clean(text)) else { return }
    app.ai.draft(orderId: o.id)
    replace(with: o.id)
  }

  private func byHand() {
    guard let job = app.job(jobId), let o = app.makeDraft(job: job, ask: clean(text)) else { return }
    var h = o
    h.draftSource = .HAND
    app.saveOrderRaw(h)
    replace(with: o.id)
  }

  private func replace(with id: String) {
    span?.end("success")
    if !nav.home.isEmpty { nav.home.removeLast() }
    nav.home.append(.card(id))
  }
}
