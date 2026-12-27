import Foundation
import BitChordShared
import os
#if os(iOS)
import UIKit
#if DEBUG
import AVFoundation
#endif
#else
import AppKit
#endif

/// Puts songs in the order they mix best after another, by what is known of
/// them. A song never studied is left out, but for the first `study` of them.
actor AutomixQueueRanker {
    static let shared = AutomixQueueRanker()
    func rank(currentPath: String, candidatePaths: [String], currentText: String,
              candidateTexts: [String], crossfadeSeconds: Double, skipVocals: Bool, study: UInt32) -> [UInt32] {
        guard !Task.isCancelled else { return [] }
        return rankAutomixCandidates(
            currentPath: currentPath, candidatePaths: candidatePaths,
            currentText: currentText, candidateTexts: candidateTexts,
            crossfadeSeconds: crossfadeSeconds, skipVocals: skipVocals, study: study
        )
    }
}
