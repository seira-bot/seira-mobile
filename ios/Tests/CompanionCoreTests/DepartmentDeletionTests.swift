@testable import CompanionCore
import XCTest

final class DepartmentDeletionTests: XCTestCase {
    private let computerA = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "a"), access: 0)
    private let computerB = AccessBinding(runtime: RuntimeBinding(generation: 2, connectionID: "b"), access: 0)
    private let accessLostOnA = AccessBinding(runtime: RuntimeBinding(generation: 1, connectionID: "a"), access: 1)

    // MARK: - Access and dialog

    func testNoAccessWhenThePairingCannotDelete() {
        XCTAssertNil(DepartmentDeletionAccess.current(canDelete: false, binding: computerA))
        XCTAssertNil(DepartmentDeletionAccess.current(canDelete: true, binding: nil))
        XCTAssertEqual(DepartmentDeletionAccess.current(canDelete: true, binding: computerA), computerA)
    }

    func testDialogStaysOpenWhileTheSameAccessIsLiveWithAdminScope() {
        let current = DepartmentDeletionAccess.current(canDelete: true, binding: computerA)
        XCTAssertTrue(DepartmentDeletionAccess.keepsDialog(for: computerA, current: current))
    }

    func testDialogClosesWhenLiveStatusOrAdminScopeEndsOnTheSameBinding() {
        // Offline, connecting or no admin scope: the binding is the same, but canDelete is false.
        let current = DepartmentDeletionAccess.current(canDelete: false, binding: computerA)
        XCTAssertFalse(DepartmentDeletionAccess.keepsDialog(for: computerA, current: current))
    }

    func testDialogClosesOnAComputerChangeOrAccessLoss() {
        XCTAssertFalse(DepartmentDeletionAccess.keepsDialog(for: computerA, current: computerB))
        XCTAssertFalse(DepartmentDeletionAccess.keepsDialog(for: computerA, current: accessLostOnA))
        XCTAssertFalse(DepartmentDeletionAccess.keepsDialog(for: computerA, current: nil))
    }

    // MARK: - Pending deletions

    func testAPendingDeletionHidesTheActionOnlyForItsOwnAccess() {
        var pending = PendingDepartmentDeletions()
        XCTAssertNotNil(pending.begin(for: computerA))
        XCTAssertTrue(pending.isPending(for: computerA))
        XCTAssertFalse(pending.isPending(for: computerB), "a slow request on computer A must not hide the menu on computer B")
        XCTAssertFalse(pending.isPending(for: accessLostOnA))
    }

    func testASecondDeletionForTheSameAccessWaitsForTheFirst() {
        var pending = PendingDepartmentDeletions()
        XCTAssertNotNil(pending.begin(for: computerA))
        XCTAssertNil(pending.begin(for: computerA))
    }

    func testFinishClearsOnlyItsOwnRequest() {
        var pending = PendingDepartmentDeletions()
        let onA = try! XCTUnwrap(pending.begin(for: computerA))
        let onB = try! XCTUnwrap(pending.begin(for: computerB))
        pending.finish(onA, for: computerA)
        XCTAssertFalse(pending.isPending(for: computerA))
        XCTAssertTrue(pending.isPending(for: computerB))
        pending.finish(onB, for: computerB)
        XCTAssertFalse(pending.isPending(for: computerB))
    }

    func testALateAnswerDoesNotClearANewerPendingDeletion() {
        var pending = PendingDepartmentDeletions()
        let first = try! XCTUnwrap(pending.begin(for: computerA))
        pending.finish(first, for: computerA)
        let second = try! XCTUnwrap(pending.begin(for: computerA))
        pending.finish(first, for: computerA)
        XCTAssertTrue(pending.isPending(for: computerA), "a late answer of the first request must not clear the second")
        pending.finish(second, for: computerA)
        XCTAssertFalse(pending.isPending(for: computerA))
    }
}
