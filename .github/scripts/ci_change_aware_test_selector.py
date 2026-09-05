#!/usr/bin/env python3
"""
Change-aware CI test suite selector.
Analyzes git changes between the base ref and HEAD (or provided files)
and determines the relevant targeted test suites to execute.

The selector fails closed: inability to determine changed files is an
error, never an implicit "no tests" decision.
"""

import argparse
import fnmatch
import os
import subprocess
import sys
from typing import List, Set

DOMAIN_SUITES = {
    "INVENTORY": [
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
    ],
    "FINANCIAL": [
        "com.example.Phase27_14FinancialLedgerAndPaymentTest",
        "com.example.PosDataIntegrityTest",
        "com.example.Phase27_12CommerceIdentityHardeningTest",
    ],
    "PATIENTS_CLINICAL": [
        # There is currently no dedicated patient UI/clinical JUnit suite in
        # the repository. Keep the domain explicit so those changes are not
        # silently classified as unrelated; the workflow still enforces the
        # application build for such changes.
    ],
    "UI": [
        "com.example.GreetingScreenshotTest",
    ],
    "PHASE_27_19A": [
        "com.example.Phase27_19MessagingTransportArchitectureTest",
        "com.example.Phase27_18CommunicationArchitectureTest",
    ],
    "PHASE_27_21": [
        "com.example.Phase27_21NearExpiryBriefingTest",
        "com.example.Phase27_20AAIArchitectureTest",
    ],
    "PHASE_27_22": [
        "com.example.Phase27_22ExternalMessagingIntegrationTest",
        "com.example.Phase27_22BCredentialBoundaryTest",
        "com.example.Phase27_22CSecurityTest",
    ],
}

PATTERNS = {
    "INVENTORY": [
        "*Inventory*", "*inventory*", "*Batch*", "*batch*",
        "*Stock*", "*stock*", "*Outbox*", "*outbox*",
        "*Sync*", "*sync*",
        "app/src/main/java/com/example/data/InventoryBatch.kt",
        "app/src/main/java/com/example/data/InventoryItem.kt",
        "app/src/main/java/com/example/data/InventoryLedgerEntry.kt",
        "app/src/main/java/com/example/data/sync/*",
        "app/src/main/java/com/example/ui/inventory/*",
    ],
    "FINANCIAL": [
        "*Financial*", "*financial*", "*Ledger*", "*ledger*",
        "*Payment*", "*payment*", "*Pos*", "*pos*", "*POS*",
        "*Commerce*", "*commerce*", "*Dispense*", "*dispense*",
    ],
    "PATIENTS_CLINICAL": [
        "*Customer*", "*customer*", "*Patient*", "*patient*",
        "*Clinical*", "*clinical*", "*Alert*", "*alert*",
        "app/src/main/java/com/example/ui/CustomersTab.kt",
        "app/src/main/java/com/example/ui/customers/*",
        "app/src/main/java/com/example/data/Customer.kt",
        "app/src/main/java/com/example/data/CustomerMedication.kt",
        "app/src/main/java/com/example/data/ClinicalIntervention.kt",
        "app/src/main/java/com/example/data/CustomerAlert.kt",
    ],
    "UI": [
        "app/src/main/java/com/example/ui/*",
        "app/src/main/java/com/example/ui/theme/*",
        "app/src/main/java/com/example/MainActivity.kt",
        "app/src/test/java/com/example/*ScreenshotTest.kt",
    ],
    "PHASE_27_19A": [
        "*Phase27_19*", "*Phase27_18*", "*transport*", "*Transport*",
        "*communication*", "*Communication*",
        "app/src/main/java/com/example/communication/*",
        "app/src/main/java/com/example/ui/communication/*",
    ],
    "PHASE_27_21": [
        "*Phase27_21*", "*Phase27_20*", "*expiry*", "*Expiry*",
        "*briefing*", "*Briefing*", "app/src/main/java/com/example/ai/*",
    ],
    "PHASE_27_22": [
        "*Phase27_22*", "*ExternalMessaging*", "*external*", "*Twilio*",
        "*Infobip*", "*AfricasTalking*", "*sms*", "*Sms*",
    ],
    "CROSS_CUTTING": [
        "app/src/main/java/com/example/data/PharmacyRepository.kt",
        "app/src/main/java/com/example/data/PharmacyDao.kt",
        "app/src/main/java/com/example/data/PharmacyDatabase.kt",
        "app/src/main/java/com/example/ui/PharmacyViewModel.kt",
        "app/build.gradle.kts",
        "gradle/libs.versions.toml",
    ],
}

IGNORE_PATTERNS = [
    "*.md", "*.txt", "*.png", "*.jpg", "*.jpeg", "*.svg",
    ".gitignore", "metadata.json",
]


def get_changed_files(base_ref: str = None) -> List[str]:
    """Return changed files, failing closed if git cannot establish the diff."""
    try:
        if base_ref:
            res = subprocess.run(
                ["git", "diff", "--name-only", f"{base_ref}...HEAD"],
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            if res.returncode != 0:
                raise RuntimeError(
                    f"git diff against {base_ref} failed: {res.stderr.strip()}"
                )
            return [line.strip() for line in res.stdout.splitlines() if line.strip()]

        res = subprocess.run(
            ["git", "diff", "--name-only", "HEAD~1...HEAD"],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        if res.returncode == 0:
            return [line.strip() for line in res.stdout.splitlines() if line.strip()]

        res = subprocess.run(
            ["git", "diff-tree", "--no-commit-id", "--name-only", "-r", "HEAD"],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        if res.returncode == 0:
            return [line.strip() for line in res.stdout.splitlines() if line.strip()]

        raise RuntimeError(
            "Unable to determine changed files from HEAD~1 or HEAD diff-tree. "
            "Refusing to silently skip validation."
        )
    except Exception as exc:
        print(f"ERROR: change detection failed: {exc}", file=sys.stderr)
        raise SystemExit(2)


def match_any(file_path: str, patterns: List[str]) -> bool:
    for pattern in patterns:
        if fnmatch.fnmatch(file_path, pattern) or fnmatch.fnmatch(os.path.basename(file_path), pattern):
            return True
        literal = pattern.strip("*")
        if literal and literal in file_path:
            return True
    return False


def select_suites(changed_files: List[str]) -> Set[str]:
    selected: Set[str] = set()
    filtered_files = [f for f in changed_files if not match_any(f, IGNORE_PATTERNS)]
    if not filtered_files:
        return selected

    if any(match_any(f, PATTERNS["CROSS_CUTTING"]) for f in filtered_files):
        # Shared repository/VM/database/build boundaries can affect every
        # previously hardened domain. Include UI smoke coverage as well.
        for domain in [
            "INVENTORY", "FINANCIAL", "PATIENTS_CLINICAL", "UI",
            "PHASE_27_19A", "PHASE_27_21", "PHASE_27_22",
        ]:
            selected.update(DOMAIN_SUITES[domain])
        return selected

    for file_path in filtered_files:
        for domain, patterns in PATTERNS.items():
            if domain == "CROSS_CUTTING":
                continue
            if match_any(file_path, patterns):
                selected.update(DOMAIN_SUITES[domain])

    return selected


def main() -> None:
    parser = argparse.ArgumentParser(description="Change-aware test suite selector")
    parser.add_argument("--base", help="Git base ref or commit SHA", default=None)
    parser.add_argument("--files", nargs="*", help="Explicit list of changed files", default=None)
    parser.add_argument("--gradle-args", action="store_true", help="Output Gradle CLI arguments")
    parser.add_argument(
        "--domain",
        help="Explicit domain (INVENTORY, FINANCIAL, PATIENTS_CLINICAL, UI, PHASE_27_19A, PHASE_27_21, PHASE_27_22, ALL)",
        default=None,
    )

    args = parser.parse_args()

    if args.domain:
        domain = args.domain.upper()
        if domain in DOMAIN_SUITES:
            suites = set(DOMAIN_SUITES[domain])
        elif domain == "ALL":
            suites = set()
            for domain_suites in DOMAIN_SUITES.values():
                suites.update(domain_suites)
        else:
            print(f"ERROR: Unknown domain: {args.domain}", file=sys.stderr)
            raise SystemExit(1)
    else:
        files = args.files if args.files is not None else get_changed_files(args.base)
        suites = select_suites(files)

    if args.gradle_args:
        print(" ".join(f'--tests "{suite}"' for suite in sorted(suites)))
    else:
        if suites:
            for suite in sorted(suites):
                print(suite)
        else:
            print("No targeted unit-test suites selected.")


if __name__ == "__main__":
    main()
