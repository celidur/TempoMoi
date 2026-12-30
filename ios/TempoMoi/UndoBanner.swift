import Accessibility
import SwiftUI

struct UndoBanner: View {
    let model: AppModel
    let listID: String?
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver

    var body: some View {
        if let undo = model.undo, undo.listID == listID {
            HStack {
                Text(undo.message).lineLimit(2)
                Spacer()
                Button { model.undoLast() } label: {
                    Text("Annuler").fontWeight(.semibold).frame(minWidth: 44, minHeight: 44).contentShape(.rect)
                }
            }
            .font(.subheadline)
            .padding(.horizontal)
            .background(.regularMaterial, in: .rect(cornerRadius: 16))
            .shadow(color: .black.opacity(0.12), radius: 8, y: 2)
            .padding([.horizontal, .bottom])
            .transition(.move(edge: .bottom).combined(with: .opacity))
            .task(id: undo.id) {
                AccessibilityNotification.Announcement(undo.message).post()
                // Avec VoiceOver, le bandeau reste : cinq secondes ne suffisent pas pour l'atteindre.
                guard !voiceOver, (try? await Task.sleep(for: .seconds(5))) != nil else { return }
                withAnimation { model.undo = nil }
            }
        }
    }
}
