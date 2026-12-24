#!/usr/bin/env python3
"""Validate the source AndroidManifest.xml as actual XML, including duplicate attributes."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
manifest = root / "app/src/main/AndroidManifest.xml"
try:
    tree = ET.parse(manifest)
except ET.ParseError as exc:
    print(f"FAIL manifest XML parse: {exc}")
    sys.exit(1)
ns = {"android": "http://schemas.android.com/apk/res/android"}
service = next((node for node in tree.getroot().iter("service")
                if node.get("{http://schemas.android.com/apk/res/android}name", "").endswith(".FastChargingTileService")), None)
if service is None:
    print("FAIL FastChargingTileService missing")
    sys.exit(1)
icon = service.get("{http://schemas.android.com/apk/res/android}icon")
if icon != "@drawable/ic_qs_fast_charging":
    print(f"FAIL FastChargingTileService icon: {icon!r}")
    sys.exit(1)
print("PASS AndroidManifest.xml well-formed; FastChargingTileService icon is canonical")
