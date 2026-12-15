package com.liuml.apptimelimiter.core

import com.liuml.apptimelimiter.data.ProtectionMode

data class ControlSessionToken(
    val packageName: String,
    val groupId: String,
    val sessionId: String,
    val ruleVersion: Long,
    val groupVersion: Long,
    val protectionMode: ProtectionMode,
    val modeGeneration: Long,
    val foregroundGeneration: Long,
)

object ControlSessionTokenPolicy {
    fun isStructurallyValid(token: ControlSessionToken): Boolean =
        token.packageName.isNotBlank() &&
            token.sessionId.isNotBlank() &&
            token.ruleVersion >= 0L &&
            token.groupVersion >= 0L &&
            token.modeGeneration >= 0L &&
            token.foregroundGeneration >= 0L

    fun matches(
        token: ControlSessionToken,
        current: ControlSessionToken,
    ): Boolean = isStructurallyValid(token) &&
        isStructurallyValid(current) &&
        token == current

    fun canAdoptSessionForIncident(
        current: ControlSessionToken,
        currentIncident: String,
        candidate: ControlSessionToken,
        candidateIncident: String,
    ): Boolean = isStructurallyValid(current) &&
        isStructurallyValid(candidate) &&
        currentIncident.isNotBlank() &&
        currentIncident == candidateIncident &&
        current.packageName == candidate.packageName &&
        current.groupId == candidate.groupId &&
        current.ruleVersion == candidate.ruleVersion &&
        current.groupVersion == candidate.groupVersion &&
        current.protectionMode == candidate.protectionMode &&
        current.modeGeneration == candidate.modeGeneration &&
        current.foregroundGeneration == candidate.foregroundGeneration
}
