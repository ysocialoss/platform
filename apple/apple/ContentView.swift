//
//  ContentView.swift
//  apple
//
//  Created by Dustin Meyer on 30.12.26.
//

import SharedLogic
import SwiftUI

/// The public changelog, loaded through the shared Kotlin client.
struct ContentView: View {
    private enum Phase {
        case loading
        case loaded([ChangelogRelease])
        case failed(message: String)
    }

    @State private var phase = Phase.loading
    @State private var attempt = 0

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("What's new")
        }
        .task(id: attempt) { await load() }
    }

    @ViewBuilder
    private var content: some View {
        switch phase {
        case .loading:
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .loaded(let releases) where releases.isEmpty:
            ContentUnavailableView("No releases yet", systemImage: "shippingbox")
        case .loaded(let releases):
            List(releases, id: \.id) { release in
                Section(release.tag) {
                    ForEach(release.entries, id: \.id) { entry in
                        Text(entry.title)
                    }
                }
            }
        case .failed(let message):
            ContentUnavailableView {
                Label("Couldn't load the changelog", systemImage: "wifi.exclamationmark")
            } description: {
                Text(message)
            } actions: {
                Button("Try again") { attempt += 1 }
            }
        }
    }

    private func load() async {
        phase = .loading
        do {
            let page = try await YsocialAPI.client.changelog.page(before: nil)
            phase = .loaded(page.releases)
        } catch is CancellationError {
            // The view went away.
        } catch {
            phase = .failed(message: error.apiError?.traceCode ?? error.localizedDescription)
        }
    }
}

#Preview {
    ContentView()
}
