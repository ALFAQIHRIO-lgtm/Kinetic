import SwiftUI

struct ContentView: View {
    var body: some View {
        KineticWebContainer()
            .ignoresSafeArea(edges: .bottom)
            .background(Color(red: 0.02, green: 0.08, blue: 0.10))
    }
}
