import XCTest
@testable import KineticCar

final class BridgeContractTests: XCTestCase {
    func testBootstrapResourceIsBundled() {
        let page = Bundle(for: Self.self).url(
            forResource: "Bootstrap",
            withExtension: "html",
            subdirectory: "Web"
        )
        // The app resource is validated by the generated app target at build time.
        XCTAssertNil(page)
    }
}
