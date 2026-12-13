# Release approval — Melodee Android 2026.12.2

- **Version:** `2026.12.2`
- **Repository:** `melodee-project/melodee-android-app`
- **Approving authority:** Repository owner (GitHub `sphildreth`), via this session
- **Approval date:** 2026-12-13
- **Policy references:** [docs/RELEASING.md](../../../docs/RELEASING.md) (CalVer
  `YYYY.MM.MICRO` and the signed sideload workflow); the monorepo release ADR-0016 is not
  applicable to this Android repository, so no `/api/v2` or monorepo component bump is
  implied.

## Authorization reference

The owner's instruction, quoted verbatim:

> use the release skill and publish a new release and a apk

## Version rationale

The latest published product tag is `v2026.12.1`. This release contains backward-compatible
listener/UX additions, phone voice playback and corrections, so the next CalVer micro
release is `2026.12.2` with versionCode `20261202`. No package id, minimum SDK or public
intent contract is removed.

## Authorized actions

- Prepare the release branch, version bump, changelog and documentation.
- Open and merge the release pull request into `main`.
- Create and push the annotated tag `v2026.12.2`.
- Publish the GitHub release with the signed `melodee-2026.12.2.apk` and `SHA256SUMS`.
- Verify the release workflow and downloaded artifact.

## Explicitly withheld

- Any `melodee-project/melodee` monorepo release, component version bump or API contract
  change.
- Container image publication, deployment, server changes or qualification-status changes.
- Google Play Store publication or signing-key changes.
- Any other version or tag.

## Notes

The release is a signed sideload APK, not a Play Store publication. The existing release
signing secrets and certificate are reused; no secret material is recorded here.
