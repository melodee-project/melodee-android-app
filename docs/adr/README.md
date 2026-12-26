# Architecture Decision Records

ADRs record decisions, their rationale and consequences. **Accepted** records reflect explicit product direction or the starter implementation choice described in the record. A proposal is not an implemented guarantee. Amend a record only to clarify it; supersede it with a new numbered record when changing its decision.

| Record | Decision | Status |
|---|---|---|
| [0001](0001-streaming-only.md) | Streaming-only consumption | Accepted — user requirement |
| [0002](0002-context-aware-prefetch.md) | Context-aware prefetch and resilient playback | Accepted behavior; tuning proposed |
| [0003](0003-session-continuity.md) | Transparent authentication and session continuity | Accepted — user requirement |
| [0004](0004-native-stack.md) | Native Kotlin, Compose and Media3 starter | Accepted for starter; revisit with evidence |
| [0005](0005-one-playback-session.md) | Service-owned player and authoritative queue | Accepted architecture |
| [0006](0006-cache-identity-and-bounds.md) | Stable scoped identity and bounded temporary cache | Accepted architecture; integrated executor pending |
| [0007](0007-build-and-compatibility.md) | Pinned build baseline and SDK support | Superseded by [0010](0010-modern-build-toolchain.md); SDK floor retained |
| [0008](0008-demo-and-live-boundaries.md) | Honest runnable demo and explicit live integration boundary | Superseded by [0013](0013-authenticated-only-startup.md) |
| [0009](0009-rotation-ambiguity.md) | Treat uncertain refresh rotation explicitly | Accepted client behavior; server recovery decision open |
| [0010](0010-modern-build-toolchain.md) | Modern AGP 9.5.3 / Gradle 9.9.4 toolchain and built-in Kotlin | Accepted — current build baseline; 2026-12-22 dependency refresh |
| [0011](0011-live-native-api-integration.md) | Live native API, secure sessions and bounded streaming cache | Superseded by [0014](0014-native-api-v1-device-authorization.md) for endpoints, credential model, pagination and streaming |
| [0012](0012-google-sign-in-plan.md) | Google sign-in plan and temporary placeholder | Proposed; server Google auth disabled |
| [0013](0013-authenticated-only-startup.md) | Authenticated-only startup and no in-app demo catalog | Accepted — current product behavior |
| [0014](0014-native-api-v1-device-authorization.md) | Native API v1 migration and the Android device-authorization credential model | Accepted for local implementation; live/vehicle qualification pending |
| [0015](0015-listener-index-display-context-and-mix.md) | Listener index, track display context, configurable shuffle mix and self avatar | Accepted for local implementation (`6ddf418`); 1.9.0 server deployment pending |
| [0016](0016-phone-voice-playback.md) | Phone voice playback, App Actions and assistant boundaries | Accepted for local implementation; Assistant NLU/Gemini/vehicle qualification pending |
| [0017](0017-api-1-17-catalog-adoption.md) | Melodee API 1.17.0 adoption and catalog enhancements | Accepted for local implementation; live 1.17.0/device qualification pending |
| [0018](0018-paged-mix-presence-and-list-counts.md) | List-level listener counts, paged Shuffle Mix and explicit playback presence | Accepted for local implementation; server capabilities released in 1.18.0 and included in the 1.20.2 target; live/device qualification pending |
| [0019](0019-continuous-mix-recovery-and-queue-scale.md) | Continuous favorites mix, bounded playback recovery and scalable queue persistence | Accepted for local implementation; physical fixture evidence recorded; live/soak/vehicle qualification pending |
| [0020](0020-api-1-20-configurable-pagination.md) | API 1.20.2 target and server-configured pagination | Accepted for local implementation; 44-test fixture device regression passed; live 1.20.2/vehicle qualification pending |

## Template

Every new ADR includes date, status, context, decision, consequences, alternatives considered, verification and supersession links. Decisions that change user-confirmed scope require explicit product direction. Do not alter accepted requirements simply to make an implementation easier.

## Ordering and precedence

The current user's explicit requirements govern product scope. PRD is the product contract, SPEC is the technical target, ADRs explain why, and IMPLEMENTATION tracks work and evidence. A code comment or mockup cannot silently override them. Resolve a conflict in writing before implementing incompatible behavior.
