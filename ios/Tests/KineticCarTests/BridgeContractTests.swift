import XCTest
@testable import KineticCar

final class BridgeContractTests: XCTestCase {
    func testOnlyDeclaredNativeMethodsAreAllowed() {
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("backup.export"))
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("biometric.authenticate"))
        XCTAssertFalse(KineticBridgeContract.allowedMethods.contains("bluetooth.rawSocket"))
        XCTAssertFalse(KineticBridgeContract.allowedMethods.contains("native.invoke"))
    }
}
