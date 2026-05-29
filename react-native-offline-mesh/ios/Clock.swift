import Foundation

protocol Clock {
  func nowSeconds() -> Int
}

final class SystemClock: Clock {
  func nowSeconds() -> Int {
    Int(Date().timeIntervalSince1970)
  }
}
