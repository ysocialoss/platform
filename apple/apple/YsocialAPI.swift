//
//  YsocialAPI.swift
//  apple
//

import Foundation
import SharedLogic

/// The shared Kotlin API client. One per process.
enum YsocialAPI {
    static let client = YsocialClient(baseUrl: "https://ysocial.cc", tokenStore: nil)
}

extension Error {
    /// The API failure behind an error thrown by the shared Kotlin code, if it is one.
    var apiError: ApiError? {
        (self as NSError).userInfo["KotlinException"] as? ApiError
    }
}
