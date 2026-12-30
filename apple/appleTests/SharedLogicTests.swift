//
//  SharedLogicTests.swift
//  appleTests
//

import SharedLogic
import Testing
@testable import apple

/// The bridge between Swift and the shared Kotlin code.
struct SharedLogicTests {

    /// Without `@Throws` on the Kotlin side, this would terminate the app instead of throwing.
    @Test func kotlinErrorsReachSwift() async throws {
        // Port 1: nothing listens there, so the connection is refused.
        let client = YsocialClient(baseUrl: "http://127.0.0.1:1", tokenStore: nil)
        do {
            _ = try await client.auth.sessionOnce()
            Issue.record("Expected an error")
        } catch {
            let apiError = try #require(error.apiError)
            #expect(apiError.status == 0)
            #expect(apiError.traceCode == "YS-0001")
        }
    }
}
