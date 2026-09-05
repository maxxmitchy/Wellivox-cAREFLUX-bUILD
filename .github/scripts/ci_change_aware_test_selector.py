#!/usr/bin/env python3
"""
Change-aware CI test suite selector.
Analyzes git changes between the base ref and HEAD (or provided files)
and determines the relevant targeted test suites to execute.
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
        "*Inventory*",
        "*inventory*",
        "*Batch*",
        "*batch*",
        "*Stock*",
        "*stock*",
        "*Outbox*",
        "*outbox*",
        "*Sync*",
        "*sync*",
        "app/src/main/java/com/example/data/InventoryBatch.kt",
        "app/src/main/java/com/example/data/InventoryItem.kt",
        "app/src/main/java/com/example/data/InventoryLedgerEntry.kt",
        "app/src/main/java/com/example/data/sync/*",
        "app/src/main/java/com/example/ui/inventory/*",
    ],
    "FINANCIAL": [
        "*Financial*",
        "*financial*",
        "*Ledger*",
        "*ledger*",
        "*Payment*",
        "*payment*",
        "*Pos*",
        "*pos*",
        "*POS*",
        "*Commerce*",
        "*commerce*",
        "*Dispense*",
        "*dispense*",
    ],
    "PHASE_27_19A": [
        "*Phase27_19*",
        "*Phase27_18*",
        "*transport*",
        "*Transport*",
        "*communication*",
        "*Communication*",
        "app/src/main/java/com/example/communication/*",
        "app/src/main/java/com/example/ui/communication/*",
    ],
    "PHASE_27_21": [
        "*Phase27_21*",
        "*Phase27_20*",
        "*expiry*",
        "*Expiry*",
        "*briefing*",
        "*Briefing*",
        "app/src/main/java/com/example/ai/*",
    ],
    "PHASE_27_22": [
        "*Phase27_22*",
        "*ExternalMessaging*",
        "*external*",
        "*Twilio*",
        "*Infobip*",
        "*AfricasTalking*",
        "*sms*",
        "*Sms*",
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
    "*.md",
    "*.txt",
    "*.png",
    "*.jpg",
    "*.jpeg",
    "*.svg",
    ".gitignore",
    "metadata.json",
]

def get_changed_files(base_ref: str = None) -> List[str]:
    try:
        if base_ref:
            cmd = ["git", "diff", "--name-only", f"{base_ref}...HEAD"]
            res = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
            if res.returncode == 0 and res.stdout.strip():
                return [l.strip() for l in res.stdout.strip().splitlines() if l.strip()]
        
        # Try diff against HEAD~1
        res = subprocess.run(["git", "diff", "--name-only", "HEAD~1...HEAD"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        if res.returncode == 0 and res.stdout.strip():
            return [l.strip() for l in res.stdout.strip().splitlines() if l.strip()]

        # Try git diff-tree for single commit
        res = subprocess.run(["git", "diff-tree", "--no-commit-id", "--name-only", "-r", "HEAD"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        if res.returncode == 0 and res.stdout.strip():
            return [l.strip() for l in res.stdout.strip().splitlines() if l.strip()]

        # Try working tree status
        status_res = subprocess.run(["git", "status", "--porcelain"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        if status_res.returncode == 0 and status_res.stdout.strip():
            return [l[3:].strip() for l in status_res.stdout.strip().splitlines() if l[3:].strip()]
        return []
    except Exception as e:
        print(f"Warning: git diff error ({e})", file=sys.stderr)
        return []

def match_any(file_path: str, patterns: List[str]) -> bool:
    for pattern in patterns:
        if fnmatch.fnmatch(file_path, pattern) or fnmatch.fnmatch(os.path.basename(file_path), pattern):
            return True
        if pattern.strip("*") in file_path:
            return True
    return False

def select_suites(changed_files: List[str]) -> Set[str]:
    selected = set()
    filtered_files = [f for f in changed_files if not match_any(f, IGNORE_PATTERNS)]
    if not filtered_files:
        return selected

    is_cross_cutting = False
    for f in filtered_files:
        if match_any(f, PATTERNS["CROSS_CUTTING"]):
            is_cross_cutting = True
            break

    if is_cross_cutting:
        # Run union of key affected core domains
        for domain in ["INVENTORY", "FINANCIAL", "PHASE_27_19A", "PHASE_27_21", "PHASE_27_22"]:
            selected.update(DOMAIN_SUITES[domain])
        return selected

    for f in filtered_files:
        for domain, pats in PATTERNS.items():
            if domain == "CROSS_CUTTING":
                continue
            if match_any(f, pats):
                selected.update(DOMAIN_SUITES[domain])

    return selected

def main():
    parser = argparse.ArgumentParser(description="Change-aware test selector")
    parser.add_argument("--base", help="Git base ref or commit SHA", default=None)
    parser.add_argument("--files", nargs="*", help="Explicit list of changed files", default=None)
    parser.add_argument("--gradle-args", action="store_true", help="Output as Gradle CLI arguments")
    parser.add_argument("--domain", help="Explicitly select a domain (INVENTORY, FINANCIAL, PHASE_27_19A, etc.)", default=None)

    args = parser.parse_args()

    if args.domain:
        domain = args.domain.upper()
        if domain in DOMAIN_SUITES:
            suites = set(DOMAIN_SUITES[domain])
        elif domain == "ALL":
            suites = set()
            for s in DOMAIN_SUITES.values():
                suites.update(s)
        else:
            print(f"Unknown domain: {args.domain}", file=sys.stderr)
            sys.exit(1)
    else:
        files = args.files if args.files is not None else get_changed_files(args.base)
        suites = select_suites(files)

    if not suites:
        if args.gradle_args:
            # If no relevant tests, output nothing or default minimal sanity
            print("")
        else:
            print("No targeted tests required for changed files.")
        return

    if args.gradle_args:
        args_list = [f'--tests "{s}"' for s in sorted(suites)]
        print(" ".join(args_list))
    else:
        for s in sorted(suites):
            print(s)

if __name__ == "__main__":
    main()
