# Fresh internet API review and Artemis invariants

This follow-up review fetched the current heads and typed contracts directly from the official
provider GitHub repositories. It did not reuse only training knowledge or an old summary. The
returned heads happened to match the previous fetched heads; the important new findings came
from inspecting **additional files**, particularly Anthropic's version constant/client and Gemini's
complete finish enum. Previous claims of a complete current-contract review were too broad.

## Findings and implemented corrections

### Anthropic: version and key authentication

The current SDK's `_constants.py` sets `ANTHROPIC_API_VERSION = "2026-10-21"`, and `_client.py`
sends `Authorization: Bearer <api_key>`. The upstream breaking-change commit explicitly changes
both the old version constant and the former `X-Api-Key` construction. The Android adapter now
matches these current defaults. Existing typed text/JPEG messages, system text, `max_tokens` and
end-turn/refusal handling remain supported by the inspected types.

Sources:
- [Version constant](https://github.com/anthropics/anthropic-sdk-python/blob/aa42e66e3bee28e1786f4dc652973fd5d3689765/src/anthropic/_constants.py)
- [Authentication implementation](https://github.com/anthropics/anthropic-sdk-python/blob/aa42e66e3bee28e1786f4dc652973fd5d3689765/src/anthropic/_client.py)
- [Breaking change](https://github.com/anthropics/anthropic-sdk-python/commit/db219aecb432223f1ef081fdfc95ac0094906429)
- [Message request](https://github.com/anthropics/anthropic-sdk-python/blob/aa42e66e3bee28e1786f4dc652973fd5d3689765/src/anthropic/types/message_create_params.py)

This is source-contract alignment, not proof of account access, model support, or a statement that
the older version has ceased to work. No version-date guessing or automatic downgrade is used.

### OpenAI: Responses is primary, Chat Completions remains an explicit option

The current official README identifies Responses as the primary API. Android previously offered
only Chat Completions; it now has an explicit **Responses / Chat Completions** choice. Existing
preferences keep Chat Completions; no hidden API change or automatic API fallback occurs.

Responses uses `/v1/responses`, separate instructions, typed `input_text`/`input_image`, image detail
`auto`, JSON mode under `text.format`, and `max_output_tokens`. It is stateless from the app's
perspective (`store=false`, no previous-response ID), without hosted tools or background jobs.
The decoder walks the output array, not a presumed first text item or SDK-only `output_text`
property. It ignores reasoning items and requires completed assistant messages, rejecting refusals,
incomplete/failed/pending output and tool calls. The same cancellation/fallback transport is reused.

Sources:
- [Current README](https://github.com/openai/openai-python/blob/cdf455a50c579c4a5ee279d627a138828e1db2b3/README.md)
- [Request parameters](https://github.com/openai/openai-python/blob/cdf455a50c579c4a5ee279d627a138828e1db2b3/src/openai/types/responses/response_create_params.py)
- [Response/status/incomplete details](https://github.com/openai/openai-python/blob/cdf455a50c579c4a5ee279d627a138828e1db2b3/src/openai/types/responses/response.py)
- [Image input](https://github.com/openai/openai-python/blob/cdf455a50c579c4a5ee279d627a138828e1db2b3/src/openai/types/responses/response_input_image_param.py)
- [Text formatting](https://github.com/openai/openai-python/blob/cdf455a50c579c4a5ee279d627a138828e1db2b3/src/openai/types/responses/response_text_config_param.py)

The source recommends JSON Schema for models that support it. This adapter still uses JSON-object
mode plus strict local grammar and task-schema validation, **not provider-enforced per-role schemas**.
Arbitrary models are not guaranteed to support this format. Model-specific reasoning-effort and
verbosity controls are not yet exposed; defaults are omitted rather than guessing unsupported values.

### Gemini: policy blocks and continuation are not successful actions

The current SDK finish enum includes `ESCALATION`, `PUP_LIMITED_DISABLED` and `MODEL_ARMOR`.
These now join the no-fallback refusal classification. `MODEL_ARMOR` is described as Vertex-only;
recognizing it defensively does not mean the app implements Vertex. `CONTINUATION` means generation
is not complete and is now classified as truncated, even when partial text happens to parse.
Android does not yet implement continuation-token exchanges. It can try a configured fallback,
but cannot execute the partial result. Existing `generateContent`, key header, system instruction,
JSON MIME and typed inline JPEG contracts remain in use.

Source: [Current Gemini types and finish reasons](https://github.com/googleapis/python-genai/blob/ea7aaf659be334c2754b8faecf1836690e8cadfc/google/genai/types.py)
and [origin/auth client](https://github.com/googleapis/python-genai/blob/ea7aaf659be334c2754b8faecf1836690e8cadfc/google/genai/_api_client.py).

## Customization without changing task semantics

New settings are persisted as non-secret preferences, passed to both connection checks and tasks,
and preserved during same-provider fallback:

| Setting | Android behavior |
| --- | --- |
| Provider, model, optional fallback | User-selected; same provider/key/API for fallback, with no hidden cross-provider transfer. |
| OpenAI API family | Explicit Chat Completions or Responses; existing behavior preserved by default. |
| Maximum output tokens | Editable 256–65536, default 4096. Maps to each provider's own field. Application bounds are not model entitlements. Reasoning may consume the budget. |
| Cloud consent / image sharing | Independent opt-ins; not bypassed by API selection. |
| Execution profile / turn budget | Existing Flash/Pro controls and explicit 0 = unlimited turn budget remain. |

Changing API family or output budget cancels/invalidates a pending connection test. The UI blocks
invalid budgets and all settings edits during an active task. Provider safety refusals cannot be
bypassed by changing runtime retry behavior. A larger output budget does not remove the response-byte
limit or per-call network deadlines and can increase billing/latency. No arbitrary endpoint URL or
raw-header editor was added: sending users' keys to custom hosts needs a separate security/consent design.

## Artemis reference, not an invented parity claim

Compared against the actual reference sources in this checkout:

- `artemis/llm/router.py`: `ModelEndpoint`, provider routing, per-model settings, timeout,
  thinking/reasoning configuration and custom endpoint behavior.
- `artemis/services/llm.py`: per-agent/per-utility endpoint resolution, reliability, observed fallback.
- `artemis/llm/reliability.py`, `artemis/llm/structured.py`: failure and structured-output policies.
- `apps/android_voice/FEATURE_PARITY.md` and `parity.json`: explicit native gaps.

**This pass does not modify the original Python engine, native AgentEngine, action inventory,
planner/operator/checker flow, approval gate, or device executor.** Provider configuration stays at
the model boundary. This preserves the native engine's existing semantics; it does **not** mean that
the native engine is already identical to the Python engine.

Still partial/missing relative to Artemis: full per-role/per-utility and cross-provider key routing,
original retry/pause/resume policy, usage/cost metering, full structured-output integration,
model-specific thinking controls, all providers/custom deployments, original memory compression,
full Pro orchestration, media/output/data pipelines and privilege-dependent Android features.
No feature is removed from the required scope by this review. The tracked inventory remains
2 blocked, 19 missing, 50 partial; these are coverage classifications, not success percentages.

The requested **99% task-completion/accuracy target is not measured or guaranteed**. Establishing it
requires a paired Python/native suite on the same tasks, devices, app versions, models and settings,
with independently checked outcomes, repeats, failures, latency, tokens/cost and recovery evidence.
Neither valid HTTP/JSON nor passing unit tests supplies that benchmark.

## Verification gates

`ResponsesApiTest` exercises request/image shape, stateless behavior, non-first text output,
refusals/incomplete statuses, unexpected tools, output limits and preservation through fallback/probes.
`ProviderCommunicationTest` pins the current Anthropic auth/version and added Gemini stop reasons.
A new device test covers API/budget preference restoration and stale-result invalidation; it must
be device-executed separately from APK compilation. Existing transport cancellation and engine
contracts remain in the regression suite. Exact CI results belong to the tested commit in PR #1.

No live authenticated request was made in this sandbox. It has no user keys and its outbound
allowlist excludes provider API hosts. Enter keys only in the app and test the selected API/model
there. Then exercise non-sensitive text/image tasks on a disposable device. This remains mandatory
before describing the integration as live-verified or performance-equivalent.
