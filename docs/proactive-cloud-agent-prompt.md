# Finish Proactive Intelligence in Alphy

Use this prompt with the [cloud agent plan](proactive-cloud-agent.md).

Implement and verify this in `egavrin/Alphy`. Check the current branch, HEAD, working tree and applicable instructions. Keep one writer and preserve unrelated work. Read `docs/proactive-cloud-agent.md`, `docs/proactive-intelligence.md` and `docs/proactive-coverage.md`. Check any private handoff available to this session. Treat old test results as evidence only for their recorded revision.

Keep the owner's installation and data intact. Use disposable profiles and isolated application IDs. Do not reset, rebase, merge, push, publish or roll out changes without a separate instruction.

## What I want

**Cloud first. The LLM agent alone decides what to prepare and designs the result UI and content.** Use the ordinary cloud provider and chat model I select in Alphy. Do not start with a local LLM, download weights or build a new inference service.

My goals come from the talk, with no form. After I allow an area, Alphy should work on its goals while I am away. The agent should decide whether anything would help, what evidence matters, what to produce and how I can use it. It may decline or ask for missing information. I should return to useful work in Assistant, continue the same saved result in Workspace and see progress and sources in Me. Opening a screen must never generate the result.

## Implementation

1. Establish the baseline and write black-box tests first. Start with one real end-to-end cloud workflow. Then cover all seven areas and nine existing capabilities through one shared mechanism. Use the scenarios as tests. Do not implement nine generators, a keyword router, a menu of fixed screens, per-area layout prompts or template selection disguised as AI.
2. Have the agent return a typed, declarative result with grounded content, evidence references, component tree, hierarchy, ordering, labels, fields, state bindings and permitted interactions. Reuse `ToolUiCatalog` and `ToolContent` where suitable. The host validates, renders and persists the actual model design. It owns consent, safety, factual checks, permissions, action execution, verified progress and accessibility. Never execute arbitrary model code. Reject invalid output. Never replace a failed generation with a hardcoded result. Keep saved work usable offline.
3. Reuse Alphy's existing provider adapters. Define explicit, revocable background consent for each area and recipient, with a daily limit of requests. Preserve existing local grants and the one-reply chat boundary. Never route private goals through public automation, general chat, search or unapproved services. Use synthetic data for verification. This task grants no permission to transmit private owner content.
4. Keep scheduling and cheap eligibility checks on the phone. Reserve work durably. Release scheduler and database locks before network I/O. Recheck scope before sending and before publication. Cancel revoked work. Never automatically resend after possible transmission. Prevent duplicate calls, stale UI, lost edits and duplicate progress.
5. Prove an actual cloud request after process exit and a saved result before reopening. Within the same goal category, vary the evidence so different content **and different interactive layouts** are useful. Show the model chose both. Test an unseen request, English and Russian, refusal, replay, revocation, offline recovery and interrupted requests. Keep live provider proof, loopback tests and previous rule-based results separate.
6. Complete the remaining applicable offline, Fold, signed-upgrade and isolated device checks against the final code. Update the matrix, pilot guide and private evidence receipt. Report any gaps separately. Follow the required review and local commit rules. Keep the owner's installation untouched. Do not stop at a plan, a mock or a successful build.
