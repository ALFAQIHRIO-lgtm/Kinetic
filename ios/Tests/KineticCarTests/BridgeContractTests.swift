import XCTest
@testable import KineticCar

final class BridgeContractTests: XCTestCase {
    func testOnlyDeclaredNativeMethodsAreAllowed() {
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("backup.export"))
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("backup.export"))
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("backup.import"))
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("biometric.status"))
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("biometric.enroll"))
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("biometric.authenticate"))
        XCTAssertTrue(KineticBridgeContract.allowedMethods.contains("biometric.disable"))
        XCTAssertFalse(KineticBridgeContract.allowedMethods.contains("bluetooth.rawSocket"))
        XCTAssertFalse(KineticBridgeContract.allowedMethods.contains("native.invoke"))
    }

    func testRequestEnvelopeRequiresSupportedVersionAndOpaqueId() {
        XCTAssertEqual(
            KineticBridgeContract.validatedRequestId("request_123", version: 1),
            "request_123"
        )
        XCTAssertNil(KineticBridgeContract.validatedRequestId("bad id", version: 1))
        XCTAssertNil(KineticBridgeContract.validatedRequestId("request_123", version: 2))
        XCTAssertNil(KineticBridgeContract.validatedRequestId(123, version: 1))
    }
}
