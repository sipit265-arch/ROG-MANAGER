# ROG MANAGER Beta 1.0 — AIO Payload Decision

- The APK is built from the current `app/` source.
- The AIO module is assembled from this template and `app/src/main/assets/payload/`.
- The ROG engine and FC payloads are copied from the current source tree, not extracted from an older AIO archive.
- APK, AIO, and ROG engine version codes are separate release fields and require the approved Beta 1.0 versioning contract.
- The embedded APK must be byte-identical to the APK built from the same source tree.
- `uninstall.sh`, `service.sh`, `customize.sh`, and `fc-recovery.sh` remain independent module lifecycle components and must retain their recovery safety guarantees.
