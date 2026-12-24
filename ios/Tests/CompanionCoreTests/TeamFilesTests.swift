import Foundation
import XCTest
@testable import CompanionCore

/// Shapes follow the server's team files contract; they are written by hand, not captured.
final class TeamFilesTests: XCTestCase {
    func testReadsAFolderAndPutsFoldersFirst() throws {
        let body = Data("""
        {"path":"reports","used":10,"cap":100,"uploadMax":50,"admin":false,"entries":[
        {"name":"b.txt","path":"reports/b.txt","kind":"file","size":10,"modifiedAt":5,"canDelete":false,"mine":false,
         "last":{"at":5,"action":"added","person":"Ada"}},
        {"name":"old","path":"reports/old","kind":"folder","size":0,"modifiedAt":1,"canDelete":false,"mine":false}]}
        """.utf8)

        let listing = try JSONDecoder().decode(TeamFilesListing.self, from: body)

        XCTAssertEqual(TeamFilesRules.sorted(listing.entries).map(\.name), ["old", "b.txt"])
    }

    func testOnlyAFileWithinTheDownloadLimitOpens() {
        func file(_ kind: String, _ size: Int) -> TeamFile {
            TeamFile(name: "a", path: "a", kind: kind, size: size, modifiedAt: 0)
        }
        XCTAssertTrue(TeamFilesRules.openable(file("file", CompanionClient.maximumFileDownloadBytes)))
        XCTAssertFalse(TeamFilesRules.openable(file("file", CompanionClient.maximumFileDownloadBytes + 1)))
        XCTAssertFalse(TeamFilesRules.openable(file("folder", 0)))
    }

    func testOnlyATeamCloudNamesATeam() throws {
        let cloud = try JSONDecoder().decode(ConfigStatus.self, from: Data(#"{"team":{"id":"t1","name":"Studio"}}"#.utf8))
        let computer = try JSONDecoder().decode(ConfigStatus.self, from: Data("{}".utf8))

        XCTAssertEqual(cloud.team?.id, "t1")
        XCTAssertNil(computer.team)
    }
}
