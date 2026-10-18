#!/usr/bin/env python3
"""Regression tests for change-aware CI routing."""

import unittest

from ci_change_aware_test_selector import ALL_SUITES, DOMAIN_SUITES, select_suites


class ChangeAwareSelectorTest(unittest.TestCase):
    def test_inventory_change_selects_inventory_only(self):
        suites = select_suites(["app/src/main/java/com/example/data/InventoryItem.kt"])
        self.assertEqual(suites, set(DOMAIN_SUITES["INVENTORY"]))

    def test_patient_change_selects_patient_contract(self):
        suites = select_suites(["app/src/main/java/com/example/data/CustomerMedication.kt"])
        self.assertEqual(suites, set(DOMAIN_SUITES["PATIENTS_CLINICAL"]))

    def test_operations_workspace_tests_select_inventory_and_task_identity_contract(self):
        for path in (
            "app/src/test/java/com/example/OperationsWorkspaceFoundationTest.kt",
            "app/src/test/java/com/example/OperationsSlice5ProductionTruthRegressionTest.kt",
            "app/src/test/java/com/example/OperationsSlice7HardeningTest.kt",
            "app/src/test/java/com/example/PharmacyHomeScreenCertificationTest.kt",
        ):
            with self.subTest(path=path):
                suites = select_suites([path])
                self.assertEqual(suites, set(DOMAIN_SUITES["INVENTORY"]))

    def test_ui_change_selects_ui_only(self):
        suites = select_suites(["app/src/main/java/com/example/ui/HomeScreen.kt"])
        self.assertEqual(suites, set(DOMAIN_SUITES["UI"]))

    def test_rescue_change_selects_rescue_only(self):
        suites = select_suites(["app/src/main/java/com/example/ui/RescueMarketplaceScreen.kt"])
        self.assertEqual(suites, set(DOMAIN_SUITES["RESCUE_MARKETPLACE"]))

    def test_ci_only_change_does_not_fan_out(self):
        self.assertEqual(select_suites([".github/workflows/change-aware-validation.yml"]), set())
        self.assertEqual(select_suites([".github/scripts/ci_change_aware_test_selector.py"]), set())

    def test_ci_plus_application_change_still_validates_application(self):
        suites = select_suites([
            ".github/workflows/change-aware-validation.yml",
            "app/src/main/java/com/example/ui/HomeScreen.kt",
        ])
        self.assertEqual(suites, set(DOMAIN_SUITES["UI"]))

    def test_docs_only_change_is_ignored(self):
        self.assertEqual(select_suites(["README.md", "docs/architecture.md"]), set())

    def test_cross_cutting_application_change_is_broad_but_not_empty(self):
        suites = select_suites(["app/src/main/java/com/example/ui/PharmacyViewModel.kt"])
        self.assertEqual(suites, ALL_SUITES)

    def test_unmapped_application_change_fails_closed_to_all_suites(self):
        suites = select_suites(["app/src/main/java/com/example/security/NewAuthorizationBoundary.kt"])
        self.assertEqual(suites, ALL_SUITES)


if __name__ == "__main__":
    unittest.main()
