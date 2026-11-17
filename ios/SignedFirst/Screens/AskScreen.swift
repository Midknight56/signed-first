import HybridKit
import SignedLogic
import SwiftUI

// 3.7 Ask

struct AskScreen: View {
  @Environment(AppModel.self) private var app
  @Environment(Navigator.self) private var nav
  var jobId: String
  var prefill: String
  @State private var text = ""
  @State private var showExamples = false
  @FocusState private var focused: Bool

  private var ready: Bool { clean(text).count >= 8 }

  var body: some View {
    let job = app.job(jobId)
    Screen {
      if let job { Text(job.name).font(Tokens.small).foregroundStyle(Tokens.inkSoft) }
      TextField(T("ask.placeholder"), text: $text, axis: .vertical)
        .lineLimit(5...10)
        .focused($focused)
        .font(Tokens.body)
        .foregroundStyle(Tokens.ink)
        .tint(Tokens.ink)
        .padding(Tokens.pad)
        .frame(minHeight: Tokens.size.textBox, alignment: .topLeading)
        .background(Tokens.sheet)
        .overlay(RoundedRectangle(cornerRadius: Tokens.corner).stroke(Tokens.rule, lineWidth: Tokens.line.rule))
        .onChange(of: text) { _, new in if new.count > 600 { text = String(new.prefix(600)) } }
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
      Button(T("ask.draft")) { draft() }.buttonStyle(.paper(.primary, full: true)).disabled(!ready)
      Button(T("ask.byHand")) { byHand() }.buttonStyle(.paper(.text, full: true))
    }
    .navigationTitle(T("ask.title"))
    .navigationBarTitleDisplayMode(.inline)
    .toolbar { ToolbarItem(placement: .topBarTrailing) { SyncChip() } }
    .onAppear {
      if text.isEmpty { text = prefill }
      focused = true
      if app.prefs.exampleCount < 3 {
        showExamples = true
        app.prefs.exampleCount += 1
        app.savePrefs()
      }
    }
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
    if !nav.home.isEmpty { nav.home.removeLast() }
    nav.home.append(.card(id))
  }
}
