#!/usr/bin/env python3
"""Select focused CI suites from changed paths.

The selector is deliberately conservative for application code and deliberately
narrow for CI-only changes. It fails closed when Git cannot establish a diff,
and it falls back to the complete defined validation matrix for any application
file that is not confidently mapped to a narrower domain.
"""

import argparse
import fnmatch
import os
import subprocess
import sys
from typing import List, Set

DOMAIN_SUITES = {
    "INVENTORY": [
        "com.example.Phase27_10BOperationsTaskIdentityTest",
        "com.example.Phase27_10BOperationsTaskMigrationTest",
        "com.example.InventoryTransactionIntegrityCorrectionTest",
        "com.example.Phase27_11ABatchArchitectureTest",
        "com.example.Phase27_11BUnifiedInventoryMutationTest",
        "com.example.Phase27_11CDurableBatchSynchronizationTest",
        "com.example.Phase27_15BInventoryAuthorityHardeningTest",
        "com.example.Phase27_15BAdversarialBatchIdentityTest",
        "com.example.Phase27_9StockTransferIdentityTest",
        "com.example.Phase27_5ArchitectureVerificationTest",
        "com.example.Phase27_2DurableOutboxVerificationTest",
        "com.example.Phase27_3DurableOutboxAndAuthAuditTest",
        "com.example.Phase27_4OutboxLineageAndAuthHardeningTest",
        "com.example.Phase27_6MutationAndAuthHardeningTest",
        "com.example.Phase27DurableOutboxRemediationTest",
        "com.example.OperationsWorkspaceFoundationTest",
        "com.example.OperationsSlice5ProductionTruthRegressionTest",
        "com.example.OperationsSlice7HardeningTest",
        "com.example.PharmacyHomeScreenCertificationTest",
        "com.example.CommunicationAndInventoryShellTest",
    ],
    "FINANCIAL": [
        "com.example.Phase27_14FinancialLedgerAndPaymentTest",
        "com.example.PosDataIntegrityTest",
        "com.example.Phase27_12CommerceIdentityHardeningTest",
    ],
    "PATIENTS_CLINICAL": [
        "com.example.Phase27_17CustomerClinicalArchitectureTest",
        "com.example.Phase26OfflineAndTenantSecurityTest",
        "com.example.BranchSecurityAndSequencingTest",
        "com.example.RosterSlice5IntegrationAndHardeningTest",
    ],
    "UI": [
        "com.example.GreetingScreenshotTest",
        "com.example.ConnectivityStatusTest",
        "com.example.ProcurementSlice1ValidationTest",
    ],
    "PHASE_27_19A": [
        "com.example.Phase27_19MessagingTransportArchitectureTest",
        "com.example.Phase27_18CommunicationArchitectureTest",
        "com.example.CommunicationAndInventoryShellTest",
    ],
    "PHASE_27_21": [
        "com.example.Phase27_21NearExpiryBriefingTest",
        "com.example.Phase27_20AAIArchitectureTest",
    ],
    "RESCUE_MARKETPLACE": [
        "com.example.RescueMatchingEngineTest",
        "com.example.RescueDomainEngineTest",
        "com.example.RescueDemandRoutingSecurityTest",
        "com.example.RescueTransferTest",
        "com.example.RescueHandoffStateTest",
    "com.example.RescueSettlementRulesTest",
    ],
    "PHASE_27_22": [
        "com.example.Phase27_22ExternalMessagingIntegrationTest",
        "com.example.Phase27_22BCredentialBoundaryTest",
        "com.example.Phase27_22CSecurityTest",
    ],
}

ALL_SUITES = {suite for values in DOMAIN_SUITES.values() for suite in values}

PATTERNS = {
    "INVENTORY": ["*Inventory*", "*inventory*", "*Batch*", "*batch*", "*Stock*", "*stock*", "*Outbox*", "*outbox*", "*Sync*", "*sync*", "*OperationsTask*", "*operations_task*", "*OperationsWorkspace*", "*OperationsSlice5ProductionTruthRegressionTest*", "*OperationsSlice7*", "*PharmacyHomeScreenCertification*", "*CommunicationAndInventoryShellTest*", "app/src/main/java/com/example/ui/inventory/*"],
    "FINANCIAL": ["*Financial*", "*financial*", "*Ledger*", "*ledger*", "*Payment*", "*payment*", "*Pos*", "*pos*", "*POS*", "*Commerce*", "*commerce*", "*Dispense*", "*dispense*"],
    "PATIENTS_CLINICAL": ["*Customer*", "*customer*", "*Patient*", "*patient*", "*Clinical*", "*clinical*", "*Alert*", "*alert*", "*RosterSlice5IntegrationAndHardeningTest*", "app/src/main/java/com/example/ui/CustomersTab.kt", "app/src/main/java/com/example/data/Customer.kt", "app/src/main/java/com/example/data/CustomerMedication.kt", "app/src/main/java/com/example/data/ClinicalIntervention.kt", "app/src/main/java/com/example/data/CustomerAlert.kt"],
    "UI": ["app/src/main/java/com/example/ui/*", "app/src/main/java/com/example/ui/theme/*", "app/src/main/java/com/example/MainActivity.kt", "app/src/test/java/com/example/*ScreenshotTest.kt", "app/src/main/java/com/example/ui/components/status/*", "app/src/test/java/com/example/ConnectivityStatusTest.kt", "*ProcurementSlice1ValidationTest*"],
    "PHASE_27_19A": ["*Phase27_19*", "*Phase27_18*", "*transport*", "*Transport*", "*communication*", "*Communication*", "app/src/main/java/com/example/communication/*", "app/src/main/java/com/example/ui/communication/*"],
    "PHASE_27_21": ["*Phase27_21*", "*Phase27_20*", "*expiry*", "*Expiry*", "*briefing*", "*Briefing*", "app/src/main/java/com/example/ai/*"],
    "RESCUE_MARKETPLACE": [
        "*Rescue*"
    ],
    "PHASE_27_22": ["*Phase27_22*", "*ExternalMessaging*", "*external*", "*Twilio*", "*Infobip*", "*AfricasTalking*", "*sms*", "*Sms*"],
}

CROSS_CUTTING_PATTERNS = [
    "app/src/main/java/com/example/data/PharmacyRepository.kt",
    "app/src/main/java/com/example/data/PharmacyDao.kt",
    "app/src/main/java/com/example/data/PharmacyDatabase.kt",
    "app/src/main/java/com/example/ui/PharmacyViewModel.kt",
    "app/build.gradle.kts",
    "gradle/libs.versions.toml",
]

CI_CONTROL_PATTERNS = [".github/workflows/*", ".github/scripts/*"]
IGNORE_PATTERNS = ["*.md", "*.txt", "*.png", "*.jpg", "*.jpeg", "*.svg", ".gitignore", "metadata.json"]


def match_any(file_path: str, patterns: List[str]) -> bool:
    return any(fnmatch.fnmatch(file_path, pattern) or fnmatch.fnmatch(os.path.basename(file_path), pattern) or (pattern.strip("*") and pattern.strip("*") in file_path) for pattern in patterns)


def get_changed_files(base_ref: str = None) -> List[str]:
    commands = []
    if base_ref:
        commands.append(["git", "diff", "--name-only", f"{base_ref}...HEAD"])
    else:
        commands.extend([
            ["git", "diff", "--name-only", "HEAD~1...HEAD"],
            ["git", "diff-tree", "--no-commit-id", "--name-only", "-r", "HEAD"],
        ])
    for command in commands:
        result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        if result.returncode == 0:
            return [line.strip() for line in result.stdout.splitlines() if line.strip()]
    print("ERROR: unable to determine changed files; refusing to skip validation.", file=sys.stderr)
    raise SystemExit(2)


def select_suites(changed_files: List[str]) -> Set[str]:
    files = [f for f in changed_files if not match_any(f, IGNORE_PATTERNS)]
    if not files or all(match_any(f, CI_CONTROL_PATTERNS) for f in files):
        return set()

    application_files = [f for f in files if not match_any(f, CI_CONTROL_PATTERNS)]
    if not application_files:
        return set()

    if any(match_any(f, CROSS_CUTTING_PATTERNS) for f in application_files):
        return set(ALL_SUITES)

    selected: Set[str] = set()
    for file_path in application_files:
        file_matched = False

        # Rescue Marketplace owns its focused validation surface, including
        # RescueMarketplaceScreen.kt. Do not double-route it into the generic
        # UI suite merely because it lives under the ui package.
        if match_any(file_path, PATTERNS["RESCUE_MARKETPLACE"]):
            selected.update(DOMAIN_SUITES["RESCUE_MARKETPLACE"])
            file_matched = True
            continue

        for domain, patterns in PATTERNS.items():
            if domain == "RESCUE_MARKETPLACE":
                continue
            if match_any(file_path, patterns):
                selected.update(DOMAIN_SUITES[domain])
                file_matched = True
        if not file_matched:
            return set(ALL_SUITES)
    return selected


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base")
    parser.add_argument("--files", nargs="*", default=None)
    parser.add_argument("--gradle-args", action="store_true")
    parser.add_argument("--domain")
    args = parser.parse_args()
    if args.domain:
        domain = args.domain.upper()
        if domain == "ALL":
            suites = set(ALL_SUITES)
        elif domain in DOMAIN_SUITES:
            suites = set(DOMAIN_SUITES[domain])
        else:
            print(f"ERROR: Unknown domain: {args.domain}", file=sys.stderr)
            raise SystemExit(1)
    else:
        suites = select_suites(args.files if args.files is not None else get_changed_files(args.base))
    if args.gradle_args:
        for suite in sorted(suites):
            print(f"--tests={suite}")
    elif suites:
        for suite in sorted(suites):
            print(suite)
    else:
        print("No targeted unit-test suites selected.")


if __name__ == "__main__":
    main()
