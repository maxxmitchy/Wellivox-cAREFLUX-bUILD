#!/usr/bin/env python3
"""Create a non-secret Firebase manifest for compile/test-only GitHub Actions jobs.

The app's real Firebase project identifiers are retained so the Google Services
Gradle plugin can generate resources. The API key is deliberately nonfunctional;
this file is created only in CI and is never committed or packaged as a real
runtime configuration.
"""
from __future__ import annotations

import json
import os
from pathlib import Path

if os.environ.get("CI", "").lower() != "true":
    raise SystemExit("Refusing to create CI Firebase configuration outside CI.")

target = Path("app/google-services.json")
if target.exists():
    # Respect an explicitly supplied CI configuration; never overwrite it.
    print("Firebase manifest already exists; preserving supplied configuration.")
    raise SystemExit(0)

manifest = {
    "project_info": {
        "project_number": "214615316254",
        "project_id": "gen-lang-client-0437874007",
        "storage_bucket": "gen-lang-client-0437874007.firebasestorage.app",
    },
    "client": [{
        "client_info": {
            "mobilesdk_app_id": "1:214615316254:android:629c3a20ba99e292a19b0f",
            "android_client_info": {
                "package_name": "com.aistudio.pharmacytracker.kbnywx"
            },
        },
        "oauth_client": [{\n            "client_id": "000000000000-ci-build-only.apps.googleusercontent.com",\n            "client_type": 3,\n            "android_info": {\n                "package_name": "com.aistudio.pharmacytracker.kbnywx",\n                "certificate_hash": "0000000000000000000000000000000000000000"\n            }\n        }],
        "api_key": [{"current_key": "ci-build-only-not-a-real-api-key"}],
        "services": {
            "appinvite_service": {"other_platform_oauth_client": []}
        },
    }],
    "configuration_version": "1",
}

target.parent.mkdir(parents=True, exist_ok=True)
target.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
print("Created ephemeral CI-only Firebase manifest (no production credentials).")
