#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MAIN="$ROOT/app/src/main/java/com/kynos88/rog/MainActivity.kt"
PROVIDER="$ROOT/app/src/main/java/com/kynos88/rog/DebugReportProvider.kt"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
python3 - "$MAIN" "$PROVIDER" "$MANIFEST" <<'PY'
from pathlib import Path
import sys
main, provider, manifest = map(lambda p: Path(p).read_text(), sys.argv[1:])
checks = {
    "SETTINGS report action": 'secondaryButton("GENERATE DEBUG REPORT") { generateDebugReport() }' in main,
    "Single Generate Debug Report entry point": main.count("generateDebugReport()") == 2,
    "ZIP archive writer": 'java.util.zip.ZipOutputStream' in main,
    "Diagnostic summary": 'report_summary.txt' in main,
    "Per-section status": 'collection_status.txt' in main and 'TIMEOUT' in main and 'UNAVAILABLE' in main,
    "Timeout guarded root collection": 'process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)' in main,
    "Storage Access Framework export": 'Intent.ACTION_CREATE_DOCUMENT' in main,
    "ZIP sharing intent": 'Intent.ACTION_SEND' in main and 'application/zip' in main,
    "Generated report history": 'showGeneratedDebugReports' in main and 'listFiles' in main,
    "Version-scoped report history": 'ROG MANAGER/Debug Reports/Release 1.0' in main and 'Debug Reports/Release 1.0' in provider,
    "Small report sizes are not rounded down to 0 KB": 'private fun formatDebugFileSize' in main and 'bytes < 1024L' in main,
    "Visible compact history card": 'DEBUG REPORT HISTORY' in main and 'refreshDebugReportHistoryCard()' in main and 'OPEN REPORT HISTORY' in main,
    "Report deletion action": 'file.delete()' in main and 'OPEN ZIP REPORT' in main and 'openDebugReportArchive(file)' in main,
    "Sensitive-data redaction": '[REDACTED]' in main and '[MAC_REDACTED]' in main,
    "Root service and FC logs collected": 'root_service_logs.txt' in main and 'aio-service.log' in main and 'fc-service.log' in main and 'daemon.log' in main and 'fastcharge.log' in main,
    "Missing log files reported explicitly": '[MISSING OR NOT READABLE]' in main,
    "No automatic upload": 'No report data is uploaded automatically.' in main,
    "Read-only share provider": 'class DebugReportProvider' in provider and 'ParcelFileDescriptor.MODE_READ_ONLY' in provider,
    "Provider path traversal guard": 'it.parentFile == base' in provider and "name.contains('/')" in provider,
    "Manifest provider registered": '.DebugReportProvider' in manifest and 'android:grantUriPermissions="true"' in manifest,
}
for name, ok in checks.items():
    print(f"{'PASS' if ok else 'FAIL'}: {name}")
if not all(checks.values()):
    raise SystemExit(1)
print(f"RESULT: {sum(checks.values())}/{len(checks)} PASS")
PY
