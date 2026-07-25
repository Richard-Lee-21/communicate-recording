package com.labours.communicaterecording.scan

data class CandidateInspectionResult(
    val safeFilename: String,
    val contentType: String,
    val totalSize: Long,
    val contentSha256: String,
)

interface CandidateInspector {
    fun inspectCandidate(contentUri: String, fallbackFileName: String? = null): CandidateInspectionResult?
}
