"""Écrit un google-services.json inventé, pour vérifier que la variante avec Crashlytics se compile.

Rien n'y est vrai : ni projet, ni clé. Le vrai fichier ne va jamais dans le dépôt (.gitignore).

Usage : python3 scripts/fake_google_services.py app/google-services.json
"""
import json
import sys

PACKAGE = "be.elbejjati.camera"
CONTENT = {
    "project_info": {"project_number": "0", "project_id": "essai-de-compilation", "storage_bucket": "essai.invalid"},
    "client": [
        {
            "client_info": {
                "mobilesdk_app_id": "1:0:android:0",
                "android_client_info": {"package_name": PACKAGE},
            },
            "oauth_client": [],
            "api_key": [{"current_key": "aucune"}],
            "services": {"appinvite_service": {"other_platform_oauth_client": []}},
        }
    ],
    "configuration_version": "1",
}

with open(sys.argv[1], "x", encoding="utf-8") as target:
    json.dump(CONTENT, target, indent=2)
