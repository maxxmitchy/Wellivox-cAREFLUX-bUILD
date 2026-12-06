package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf

@Immutable
data class CarefluxColors(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,

    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,

    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,

    val background: Color,
    val onBackground: Color,

    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val surfaceSubtle: Color,
    val surfaceMetric: Color,
    val liveIndicator: Color,

    val outline: Color,
    val outlineVariant: Color,
    val divider: Color,

    val badgeBlue: Color,
    val badgeBlueContainer: Color,

    // --- Operational & Semantic Feedback ---
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val successBorder: Color,

    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val warningBorder: Color,

    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val errorBorder: Color,

    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val infoBorder: Color,

    // --- Clinical Severity Hierarchy (Distinct from generic UI errors) ---
    val clinicalSafe: Color,
    val onClinicalSafe: Color,
    val clinicalSafeContainer: Color,

    val clinicalReview: Color,
    val onClinicalReview: Color,
    val clinicalReviewContainer: Color,
    val clinicalReviewBorder: Color,

    val clinicalCritical: Color,
    val onClinicalCritical: Color,
    val clinicalCriticalContainer: Color,
    val clinicalCriticalBorder: Color,

    // --- Operational Task States ---
    val taskPending: Color,
    val taskPendingContainer: Color,
    val taskPendingBorder: Color,

    val taskClaimed: Color,
    val taskClaimedContainer: Color,
    val taskClaimedBorder: Color,

    val taskInProgress: Color,
    val taskInProgressContainer: Color,
    val taskInProgressBorder: Color,

    val taskAwaitingVerification: Color,
    val taskAwaitingVerificationContainer: Color,
    val taskAwaitingVerificationBorder: Color,

    val taskAwaitingApproval: Color,
    val taskAwaitingApprovalContainer: Color,
    val taskAwaitingApprovalBorder: Color,

    val taskResolved: Color,
    val taskResolvedContainer: Color,
    val taskResolvedBorder: Color,

    val taskBlocked: Color,
    val taskBlockedContainer: Color,
    val taskBlockedBorder: Color,

    val taskOverdue: Color,
    val taskOverdueContainer: Color,
    val taskOverdueBorder: Color,

    // --- Connectivity & Offline Sync Semantics ---
    val syncSynced: Color,
    val syncSyncedContainer: Color,

    val syncSyncing: Color,
    val syncSyncingContainer: Color,

    val syncOffline: Color,
    val syncOfflineContainer: Color,

    val syncDelayed: Color,
    val syncDelayedContainer: Color,

    val syncError: Color,
    val syncErrorContainer: Color,

    val syncPendingUpload: Color,
    val syncPendingUploadContainer: Color,

    // --- Governance & Authorization ---
    val authRequired: Color,
    val authRequiredContainer: Color,
    val authRequiredBorder: Color,

    val approvalRequired: Color,
    val approvalRequiredContainer: Color,
    val approvalRequiredBorder: Color
)

val CarefluxLightColors = CarefluxColors(
    primary = Color(0xFF087F78), // Clinical teal from Careflux reference (--teal)
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE5F5F2), // Soft mint teal container (--teal-soft)
    onPrimaryContainer = Color(0xFF087F78),

    secondary = Color(0xFFF4F7F7),
    onSecondary = Color(0xFF172B2B),
    secondaryContainer = Color(0xFFE3EBEA),
    onSecondaryContainer = Color(0xFF172B2B),

    tertiary = Color(0xFF172B2B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEDF3FC),
    onTertiaryContainer = Color(0xFF315F9D),

    background = Color(0xFFF4F7F7), // Clean slate background (--bg)
    onBackground = Color(0xFF172B2B), // Primary ink (--ink)

    surface = Color(0xFFFFFFFF), // Card surface (--surface)
    onSurface = Color(0xFF172B2B),
    surfaceVariant = Color(0xFFF4F7F7),
    onSurfaceVariant = Color(0xFF6C7D7C), // Muted text (--muted)
    surfaceSubtle = Color(0xFFF6F9F8),
    surfaceMetric = Color(0xFFF6F9F8), // Snapshot tile surface
    liveIndicator = Color(0xFF20A58E), // Active live dot

    outline = Color(0xFF879894), // Visible neutral border for unfocused inputs and controls
    outlineVariant = Color(0xFFBAC7C3), // Softer secondary border for cards and separators
    divider = Color(0xFFE3EBEA),

    badgeBlue = Color(0xFF315F9D),
    badgeBlueContainer = Color(0xFFEDF3FC),

    // Feedback
    success = Color(0xFF087F78),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFE5F5F2),
    onSuccessContainer = Color(0xFF087F78),
    successBorder = Color(0xFFB7E4DC),

    warning = Color(0xFFA8610A), // Warm amber (--amber)
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFF4DF), // Soft amber (--amber-soft)
    onWarningContainer = Color(0xFFA8610A),
    warningBorder = Color(0xFFF2D49B),

    error = Color(0xFFB33C38), // Clinical crimson (--red)
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFF0EF), // Soft red (--red-soft)
    onErrorContainer = Color(0xFFB33C38),
    errorBorder = Color(0xFFF3C4C2),

    info = Color(0xFF315F9D), // Calm clinical blue (--blue)
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFEDF3FC), // Soft blue (--blue-soft)
    onInfoContainer = Color(0xFF315F9D),
    infoBorder = Color(0xFFBFD4F2),

    // Clinical (Distinct: Review is deep indigo/amber, Critical is saturated crimson with dark text)
    clinicalSafe = Color(0xFF16A34A),
    onClinicalSafe = Color(0xFFFFFFFF),
    clinicalSafeContainer = Color(0xFFDCFCE7),

    clinicalReview = Color(0xFF4338CA), // Medical indigo for professional clinical distinction
    onClinicalReview = Color(0xFFFFFFFF),
    clinicalReviewContainer = Color(0xFFEEF2FF),
    clinicalReviewBorder = Color(0xFFA5B4FC),

    clinicalCritical = Color(0xFF991B1B), // Deep medical maroon
    onClinicalCritical = Color(0xFFFFFFFF),
    clinicalCriticalContainer = Color(0xFFFEE2E2),
    clinicalCriticalBorder = Color(0xFFDC2626),

    // Tasks
    taskPending = Color(0xFF475569),
    taskPendingContainer = Color(0xFFF1F5F9),
    taskPendingBorder = Color(0xFFCBD5E1),

    taskClaimed = Color(0xFF0284C7),
    taskClaimedContainer = Color(0xFFE0F2FE),
    taskClaimedBorder = Color(0xFF7DD3FC),

    taskInProgress = Color(0xFF0D9488),
    taskInProgressContainer = Color(0xFFCCFBF1),
    taskInProgressBorder = Color(0xFF5EEAD4),

    taskAwaitingVerification = Color(0xFF7C3AED), // Violet
    taskAwaitingVerificationContainer = Color(0xFFEDE9FE),
    taskAwaitingVerificationBorder = Color(0xFFC4B5FD),

    taskAwaitingApproval = Color(0xFFD97706),
    taskAwaitingApprovalContainer = Color(0xFFFEF3C7),
    taskAwaitingApprovalBorder = Color(0xFFFCD34D),

    taskResolved = Color(0xFF16A34A),
    taskResolvedContainer = Color(0xFFDCFCE7),
    taskResolvedBorder = Color(0xFF86EFAC),

    taskBlocked = Color(0xFFDC2626),
    taskBlockedContainer = Color(0xFFFEE2E2),
    taskBlockedBorder = Color(0xFFFCA5A5),

    taskOverdue = Color(0xFFB91C1C),
    taskOverdueContainer = Color(0xFFFEF2F2),
    taskOverdueBorder = Color(0xFFEF4444),

    // Sync
    syncSynced = Color(0xFF16A34A),
    syncSyncedContainer = Color(0xFFDCFCE7),

    syncSyncing = Color(0xFF0284C7),
    syncSyncingContainer = Color(0xFFE0F2FE),

    syncOffline = Color(0xFFD97706),
    syncOfflineContainer = Color(0xFFFEF3C7),

    syncDelayed = Color(0xFFEA580C),
    syncDelayedContainer = Color(0xFFFFEDD5),

    syncError = Color(0xFFDC2626),
    syncErrorContainer = Color(0xFFFEE2E2),

    syncPendingUpload = Color(0xFF4F46E5),
    syncPendingUploadContainer = Color(0xFFEEF2FF),

    // Governance
    authRequired = Color(0xFF9333EA),
    authRequiredContainer = Color(0xFFF3E8FF),
    authRequiredBorder = Color(0xFFD8B4FE),

    approvalRequired = Color(0xFFD97706),
    approvalRequiredContainer = Color(0xFFFEF3C7),
    approvalRequiredBorder = Color(0xFFFCD34D)
)

val CarefluxDarkColors = CarefluxColors(
    primary = Color(0xFF00E5FF), // High-visibility surgical cyan
    onPrimary = Color(0xFF0F172A),
    primaryContainer = Color(0xFF132D37),
    onPrimaryContainer = Color(0xFF00E5FF),

    secondary = Color(0xFF1E293B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF334155),
    onSecondaryContainer = Color(0xFFCBD5E1),

    tertiary = Color(0xFFE2E8F0),
    onTertiary = Color(0xFF0F172A),
    tertiaryContainer = Color(0xFF312E81),
    onTertiaryContainer = Color(0xFFC7D2FE),

    background = Color(0xFF0B0F19), // Deep slate body
    onBackground = Color(0xFFF1F5F9),

    surface = Color(0xFF131B2A), // Dark slate card
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceSubtle = Color(0xFF0F172A),
    surfaceMetric = Color(0xFF172233),
    liveIndicator = Color(0xFF2DD4BF),

    outline = Color(0xFF1E293B),
    outlineVariant = Color(0xFF334155),
    divider = Color(0xFF1E293B),

    badgeBlue = Color(0xFF93C5FD),
    badgeBlueContainer = Color(0x33315F9D),

    // Feedback
    success = Color(0xFF00FA9A),
    onSuccess = Color(0xFF0F172A),
    successContainer = Color(0x3300FA9A),
    onSuccessContainer = Color(0xFF80FFC9),
    successBorder = Color(0xFF059669),

    warning = Color(0xFFFFB74D),
    onWarning = Color(0xFF0F172A),
    warningContainer = Color(0x33FF9800),
    onWarningContainer = Color(0xFFFFE082),
    warningBorder = Color(0xFFD97706),

    error = Color(0xFFFF4D4D),
    onError = Color(0xFF0F172A),
    errorContainer = Color(0x33FF0000),
    onErrorContainer = Color(0xFFFFB3B3),
    errorBorder = Color(0xFFDC2626),

    info = Color(0xFF38BDF8),
    onInfo = Color(0xFF0F172A),
    infoContainer = Color(0x330284C7),
    onInfoContainer = Color(0xFFBAE6FD),
    infoBorder = Color(0xFF0284C7),

    // Clinical
    clinicalSafe = Color(0xFF00FA9A),
    onClinicalSafe = Color(0xFF0F172A),
    clinicalSafeContainer = Color(0x3300FA9A),

    clinicalReview = Color(0xFF818CF8),
    onClinicalReview = Color(0xFF0F172A),
    clinicalReviewContainer = Color(0x334338CA),
    clinicalReviewBorder = Color(0xFF6366F1),

    clinicalCritical = Color(0xFFFF6B6B),
    onClinicalCritical = Color(0xFF0F172A),
    clinicalCriticalContainer = Color(0x33DC2626),
    clinicalCriticalBorder = Color(0xFFEF4444),

    // Tasks
    taskPending = Color(0xFF94A3B8),
    taskPendingContainer = Color(0xFF1E293B),
    taskPendingBorder = Color(0xFF334155),

    taskClaimed = Color(0xFF38BDF8),
    taskClaimedContainer = Color(0x330284C7),
    taskClaimedBorder = Color(0xFF0284C7),

    taskInProgress = Color(0xFF00E5FF),
    taskInProgressContainer = Color(0x3300E5FF),
    taskInProgressBorder = Color(0xFF00B4D8),

    taskAwaitingVerification = Color(0xFFA78BFA),
    taskAwaitingVerificationContainer = Color(0x337C3AED),
    taskAwaitingVerificationBorder = Color(0xFF7C3AED),

    taskAwaitingApproval = Color(0xFFFFB74D),
    taskAwaitingApprovalContainer = Color(0x33FF9800),
    taskAwaitingApprovalBorder = Color(0xFFD97706),

    taskResolved = Color(0xFF00FA9A),
    taskResolvedContainer = Color(0x3300FA9A),
    taskResolvedBorder = Color(0xFF059669),

    taskBlocked = Color(0xFFFF4D4D),
    taskBlockedContainer = Color(0x33FF0000),
    taskBlockedBorder = Color(0xFFDC2626),

    taskOverdue = Color(0xFFFF6B6B),
    taskOverdueContainer = Color(0x33DC2626),
    taskOverdueBorder = Color(0xFFEF4444),

    // Sync
    syncSynced = Color(0xFF00FA9A),
    syncSyncedContainer = Color(0x3300FA9A),

    syncSyncing = Color(0xFF38BDF8),
    syncSyncingContainer = Color(0x330284C7),

    syncOffline = Color(0xFFFFB74D),
    syncOfflineContainer = Color(0x33FF9800),

    syncDelayed = Color(0xFFFB923C),
    syncDelayedContainer = Color(0x33EA580C),

    syncError = Color(0xFFFF4D4D),
    syncErrorContainer = Color(0x33FF0000),

    syncPendingUpload = Color(0xFF818CF8),
    syncPendingUploadContainer = Color(0x334F46E5),

    // Governance
    authRequired = Color(0xFFC084FC),
    authRequiredContainer = Color(0x339333EA),
    authRequiredBorder = Color(0xFF9333EA),

    approvalRequired = Color(0xFFFFB74D),
    approvalRequiredContainer = Color(0x33FF9800),
    approvalRequiredBorder = Color(0xFFD97706)
)

val LocalCarefluxColors = staticCompositionLocalOf { CarefluxLightColors }

object AppThemeManager {
    var isDark by androidx.compose.runtime.mutableStateOf(false)

    fun toggleTheme() {
        isDark = !isDark
    }

    val currentColors: CarefluxColors
        get() = if (isDark) CarefluxDarkColors else CarefluxLightColors

    val primary: Color
        get() = currentColors.primary

    val secondary: Color
        get() = currentColors.secondary

    val tertiary: Color
        get() = currentColors.tertiary

    val background: Color
        get() = currentColors.background

    val surface: Color
        get() = currentColors.surface

    val warningRed: Color
        get() = currentColors.error

    val warningRedTitle: Color
        get() = if (isDark) Color(0xFFFFB3B3) else Color(0xFF991B1B)

    val warningRedContainer: Color
        get() = currentColors.errorContainer

    val warningRedContainerSoft: Color
        get() = if (isDark) Color(0x11FF0000) else Color(0xFFFEF2F2)

    val okGreen: Color
        get() = currentColors.success

    val okGreenContainer: Color
        get() = currentColors.successContainer

    val okGreenText: Color
        get() = if (isDark) Color(0xFF80FFC9) else Color(0xFF15803D)

    val pendingOrange: Color
        get() = currentColors.warning

    val pendingOrangeContainer: Color
        get() = currentColors.warningContainer

    val pendingOrangeBorder: Color
        get() = currentColors.warningBorder

    val slateBorderLight: Color
        get() = currentColors.outline

    val unfocusedTextFieldBorder: Color
        get() = if (isDark) Color(0xFF8E9DAE) else Color(0xFF4A5568)

    val slateBackgroundLight: Color
        get() = if (isDark) Color(0xFF0F172A) else Color(0xFFF1F5F9)

    val slateTextMedium: Color
        get() = currentColors.onSurfaceVariant
}

val TealPrimary: Color get() = AppThemeManager.primary
val TealSecondary: Color get() = AppThemeManager.secondary
val TealTertiary: Color get() = AppThemeManager.tertiary
val TealBackground: Color get() = AppThemeManager.background
val TealSurface: Color get() = AppThemeManager.surface

val TealPrimaryDark = Color(0xFF00B8D4)
val TealSecondaryDark = Color(0xFF334155)
val TealTertiaryDark = Color(0xFFF1F5F9)
val TealBackgroundDark = Color(0xFF0B0F19)
val TealSurfaceDark = Color(0xFF131B2A)

val WarningRed: Color get() = AppThemeManager.warningRed
val WarningRedTitle: Color get() = AppThemeManager.warningRedTitle
val WarningRedContainer: Color get() = AppThemeManager.warningRedContainer
val WarningRedContainerSoft: Color get() = AppThemeManager.warningRedContainerSoft

val OKGreen: Color get() = AppThemeManager.okGreen
val OKGreenContainer: Color get() = AppThemeManager.okGreenContainer
val OKGreenText: Color get() = AppThemeManager.okGreenText

val PendingOrange: Color get() = AppThemeManager.pendingOrange
val PendingOrangeContainer: Color get() = AppThemeManager.pendingOrangeContainer
val PendingOrangeBorder: Color get() = AppThemeManager.pendingOrangeBorder

val SlateBorderLight: Color get() = AppThemeManager.slateBorderLight
val UnfocusedTextFieldBorder: Color get() = AppThemeManager.unfocusedTextFieldBorder
val SlateBackgroundLight: Color get() = AppThemeManager.slateBackgroundLight
val SlateTextMedium: Color get() = AppThemeManager.slateTextMedium

