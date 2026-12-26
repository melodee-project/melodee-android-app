# Release approval — Melodee Android 2026.12.5

- **Version:** `2026.12.5`
- **Repository:** `melodee-project/melodee-android-app`
- **Approving authority:** Repository owner (GitHub `sphildreth`), via this session
- **Approval date:** 2026-12-26
- **Policy references:** [docs/RELEASING.md](../../../docs/RELEASING.md) (CalVer
  `YYYY.MM.MICRO` and the signed sideload workflow); the monorepo release ADR-0016 is not
  applicable to this Android repository, so no `/api/v2` or monorepo component bump is
  implied.

## Authorization reference

The owner's instruction, quoted verbatim:

> bump version and proceed to create a new release, ensure that all PR checks complete successfully and that apk is build for release

## Version rationale

The latest published product tag is `v2026.12.4`. This release targets the released Melodee
API 1.20.2 contract, makes Android pagination honor the server-configured page bounds, and
fixes a repeated-cursor duplicate found during physical-device regression. These are
backward-compatible additions and corrections, so the next CalVer micro release is
`2026.12.5` with versionCode `20261205`. No package id, minimum SDK, or public intent
contract is removed.

## Authorized actions

- Prepare the release branch, version bump (`2026.12.5` / `20261205`), changelog, and
  documentation.
- Run local quality and device gates and open and merge the release pull request into
  `main`.
- Create and push the annotated tag `v2026.12.5`.
- Publish the GitHub release via the release workflow with the signed
  `melodee-2026.12.5.apk` and `SHA256SUMS`.
- Verify all workflow runs for the pull request, merge commit, and tag commit succeed.

## Explicitly withheld

- Any `melodee-project/melodee` monorepo release, component version bump, or API contract
  publication.
- Container image publication, deployment, server changes, or qualification-status changes.
- Google Play Store publication or signing-key changes.
- Any other version or tag.

## Notes

The release is a signed sideload APK, not a Play Store publication. The existing release
signing secrets and certificate are reused; no secret material is recorded here.
