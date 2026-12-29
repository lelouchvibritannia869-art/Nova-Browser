

## 2026-12-29 preview-signing correction

The no-secrets PR path now generates a one-run temporary signing key inside GitHub Actions and signs the release APKs with it. The artifact is installable for preview/testing and is labelled `ephemeral-preview-signed`; the private key is not uploaded or committed. Because the key is discarded after the run, the next preview build cannot update this installation in place (uninstall first). This is not a stable production signature and is not Play Store-ready. Only a manually dispatched run on `main` with the configured production keystore can create a production-signed artifact.
