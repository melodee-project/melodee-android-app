# Release approval — Melodee Android 2026.12.4

- **Version:** `2026.12.4`
- **Repository:** `melodee-project/melodee-android-app`
- **Approving authority:** Repository owner (GitHub `sphildreth`), via this session
- **Approval date:** 2026-12-22
- **Policy references:** [docs/RELEASING.md](../../../docs/RELEASING.md) (CalVer
  `YYYY.MM.MICRO` and the signed sideload workflow); the monorepo release ADR-0016 is not
  applicable to this Android repository, so no `/api/v2` or monorepo component bump is
  implied.

## Authorization reference

The owner's instruction, quoted verbatim:

> proceed to update changelog with new version, then commit and create release. I will uninstall on the pixel.

## Version rationale

The latest published product tag is `v2026.12.3`. This patch release fixes a Compose runtime
crash (`IllegalArgumentException: Only VectorDrawables and rasterized asset types are
supported ex. PNG, JPG, WEBP`) caused by `art_placeholder.xml` being a `<shape>` drawable
rather than a `<vector>`, which was triggered whenever a server returned
`hasPrimaryArtwork=false` for a release. The next CalVer micro release is `2026.12.4` with
versionCode `20261204`. No package id, minimum SDK, or public intent contract is removed.

## Authorized actions

- Prepare the release branch, version bump (`2026.12.4` / `20261204`), changelog, and
  documentation.
- Run local quality gates and open and merge the release pull request into `main`.
- Create and push the annotated tag `v2026.12.4`.
- Publish the GitHub release via the release workflow with the signed
  `melodee-2026.12.4.apk` and `SHA256SUMS`.
- Verify all workflow runs for the PR, merge commit, and tag commit succeed.

## Explicitly withheld

- Any `melodee-project/melodee` monorepo release, component version bump, or API contract
  publication.
- Container image publication, deployment, server changes, or qualification-status changes.
- Google Play Store publication or signing-key changes.
- Any other version or tag.

## Notes

The release is a signed sideload APK, not a Play Store publication. The existing release
signing secrets and certificate are reused; no secret material is recorded here.
