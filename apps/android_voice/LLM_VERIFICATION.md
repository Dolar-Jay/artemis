# Provider communication and user-key verification

## Scope and evidence boundaries

This is a native Android client, not a proxy/backend. OpenAI, Gemini and Anthropic requests
are sent from the phone to fixed HTTPS provider origins. Automation, history and OCR remain
on-device. No analytics or user-flow tracking service was introduced.

**Do not interpret contract tests as live-provider certification.** Tests use fake credentials,
synthetic responses and loopback HTTP sockets. No live paid request was made during this audit:
no user credentials were supplied and the development sandbox does not allow provider hosts.
Model availability, billing, region/account entitlements, image compatibility and latency must
be checked on the actual phone with the user's account. A successful small text test is not a
promise that every future task or model feature will work.

## In-app flow

1. Open **Settings → Reasoning**. Select a provider, enter that provider's API key and enter an
   accessible model ID. For OpenAI choose Responses or Chat Completions; existing configurations
   stay on Chat Completions until explicitly changed. Set the maximum output-token budget
   (default 4096, application bounds 256–65536; model limits may be lower). The fallback field is optional and belongs to the **same provider/key**.
   Keys are masked by default and can be explicitly revealed. Do not paste keys into chat,
   source code, screenshots, tickets or test fixtures.
2. Review and enable session cloud consent. It permits online task/observation processing;
   image sharing still requires its separate opt-in. Key and consent are held in memory only,
   survive rotation through the ViewModel, and are not restored after process death. Switching
   provider clears both, and clears the fallback. This is not a hardware-backed secret vault.
3. Tap **Test primary model**, or independently **Test fallback model**. The disclosure warns
   that this may be billable. The probe sends a fixed synthetic JSON prompt, not the current
   task, screen, image, microphone data or history. It requires an actual `{ "ok": true }` result.
   A primary test never silently switches to fallback and conceals a bad configuration.
4. Cancel an in-progress check with its Cancel button. Changing provider/key/model/fallback/API/output-budget/
   consent cancels it and invalidates stale results. Starting a task cancels a pending test.
   A test does not request Accessibility or notification access; those are task permissions.
5. Start a safe test task. The existing consent/key/accessibility/notification preflight still
   applies to online automation. The task screen displays the last successful provider/model
   and whether fallback was used. This identifies the last successful call, not a record of
   every attempt, and is reset for each new task.
6. **Stop task** cancels the task coroutine and its HTTP call, including a fallback wait. No
   later result can cause another device action after cancellation. A request already received
   by a provider may still incur charges, and an Android gesture already dispatched can finish.

`INTERNET` is a manifest permission, not an Android runtime permission dialog. Cleartext traffic
is disabled in the app manifest. No API key is included in URL query parameters or model prompts.

## Wire contracts

| Adapter | Endpoint | Authentication | Request / accepted completion |
| --- | --- | --- | --- |
| OpenAI | `https://api.openai.com/v1/chat/completions` | `Authorization: Bearer …` | System + user messages; JSON-object mode, `store=false`, `max_completion_tokens` (default 4096); accepts only `finish_reason=stop`, without refusal/tool calls. Does not force temperature on reasoning models. |
| Gemini | `https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent` | `x-goog-api-key` header | `systemInstruction`, user parts, JSON MIME output, `maxOutputTokens` (default 4096); accepts only `finishReason=STOP`, no prompt safety block. Thought parts are not interpreted as actions. |
| OpenAI Responses (selectable) | `https://api.openai.com/v1/responses` | `Authorization: Bearer …` | Instructions + typed input text/images; JSON format under `text.format`, `store=false`, configurable `max_output_tokens`; completed assistant messages only; reasoning items ignored, no hosted tools. |
| Anthropic | `https://api.anthropic.com/v1/messages` | `Authorization: Bearer …`, `anthropic-version: 2026-10-21` | Separate system text, typed user text/image blocks, `max_tokens` (default 4096); accepts only `stop_reason=end_turn`. Thinking blocks are not interpreted as actions. |

All adapters implement their own JPEG envelope. Model IDs are validated before URL construction.
These are particular supported API families, **not support for every model a provider sells**:
Model-specific parameter requirements, models without JSON-object mode, unsupported JSON/image
modes, tool-only/realtime models and other APIs need separate support. A rejected request surfaces a safe error instead of claiming
success or silently changing the requested API. Provider default model IDs can age out.

Both the response envelope and embedded result must be strict JSON objects: no Markdown, trailing
objects, comments, single quotes, unquoted/duplicate keys, malformed numbers or excessive nesting.
A complete-looking object with a truncation/safety stop reason is still rejected. Existing task
schema/action validation and checker rules apply after provider decoding; a connection test alone
does not exercise all those task schemas.

### Optional fallback and bounded attempts

Each logical provider exchange tries the primary once and, only if distinct/configured, its fallback
once. Fallback is permitted for unavailable model (404), timeout (408), rate/quota limit (429),
server errors (5xx), network failure, truncated output or invalid responses. It is **not** permitted
for rejected keys (401), forbidden access (403), other client errors, redirects, provider refusal,
response-size limits, invalid local input or coroutine cancellation. A bounded cancellable delay
honors numeric Retry-After up to five seconds; otherwise it uses 500 ms. Exhausted provider errors
stop the engine, rather than multiplying those two attempts through the action-repair loop.
Task-schema mistakes can still use the existing bounded corrective feedback loop.

A lost connection cannot establish whether a provider processed/billed the primary request.
Therefore fallback after a network failure can incur a second charge; this is not exactly-once billing.

### HTTP and privacy controls

A shared OkHttp client pools TLS connections using platform trust. Connect/write deadlines are
15 seconds, read deadline 45 seconds, total call deadline 60 seconds **per attempt**, not per task.
Implicit transport retries and redirects are disabled. Coroutine cancellation invokes `Call.cancel()`.
Body reading is bounded at 262,144 bytes even without Content-Length, and UTF-8 decoding rejects
malformed bytes. Requests allow at most two JPEGs of 1.5 MB each and bounded task text. Encoding and
JSON validation run off the UI thread. No logging interceptor, cookie store or disk cache is added.

Provider error bodies and raw IO exceptions are discarded; UI errors contain typed safe explanations
rather than echoed credentials/task/account data. Settings, request and response string renderings
redact keys/bodies. This is defense in depth, not an independent penetration test or complete privacy
filter for screen/goal content the user has consented to send.

## Automated verification

- `ProviderCommunicationTest`: all provider auth headers/URLs, text and JPEG schemas, completion
  decoding, thinking exclusion, refusals, truncation, strict JSON, HTTP classification, bounded
  same-provider fallback, duplicate suppression, no auth/refusal fallback, cancellable backoff,
  isolated connection probes and pre-network image validation.
- `ProviderHttpTransportTest`: real loopback sockets verify POST/header handling, cross-origin
  redirect refusal, in-flight call cancellation, call deadline, error-body stripping/Retry-After,
  and unknown-length chunked-response bounds. No provider mocks are reachable from release UI.
- `CoreContractChecks`: regression coverage includes every typed provider failure terminating an
  exhausted exchange without engine-level retry multiplication or device execution.
- `ProviderKeyFlowDeviceTest`: authored device tests for consent gating, provider-switch resets,
  no key/consent persistence and result invalidation. These require an emulator/device; compiling
  the instrumentation APK does **not** count as executing them.

Run JVM tests/lint/build with the Android SDK and JDK 17:

```sh
cd apps/android_voice
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
# A connected disposable emulator/device is required for this additional gate:
./gradlew :app:connectedDebugAndroidTest
```

The standalone `tools/run_core_checks.sh` needs Kotlin 2.1.20 and Java 17, not Android.
GitHub Actions runs JVM tests, lint, both APK builds and core/inventory checks. See the PR/checks
for the exact tested commit and result; device tests and authenticated provider checks remain
separate gates. No native performance/parity percentage is established by these checks.

## Current API audit correction

The follow-up [current API review](LATEST_API_REVIEW.md) found that the previous review had not
checked Anthropic's default version constant/client auth implementation or Gemini's full finish enum.
The current implementation aligns Anthropic with the upstream 2026-10-21/Bearer contract and handles
Gemini's additional policy blocks/continuation. The older 2023-06-01 + x-api-key header combination
is no longer what this adapter emits; no claim is made about that old contract's server support.
OpenAI Responses is now separately selectable, rather than calling Chat Completions full latest-API
coverage. JSON-object mode is supported, but provider-enforced per-role JSON schemas are still a gap.

## Public source contract review

Reviewed the providers' public SDK source over the internet through GitHub (not a live API call):

- OpenAI [request parameters](https://github.com/openai/openai-python/blob/cdf455a50c579c4a5ee279d627a138828e1db2b3/src/openai/types/chat/completion_create_params.py)
  and [completion reasons](https://github.com/openai/openai-python/blob/cdf455a50c579c4a5ee279d627a138828e1db2b3/src/openai/types/chat/chat_completion.py).
- Anthropic [request parameters](https://github.com/anthropics/anthropic-sdk-python/blob/aa42e66e3bee28e1786f4dc652973fd5d3689765/src/anthropic/types/message_create_params.py)
  and [stop reasons](https://github.com/anthropics/anthropic-sdk-python/blob/aa42e66e3bee28e1786f4dc652973fd5d3689765/src/anthropic/types/message.py).
- Gemini [types/configuration/finish reasons](https://github.com/googleapis/python-genai/blob/ea7aaf659be334c2754b8faecf1836690e8cadfc/google/genai/types.py)
  and [API client authentication/origin](https://github.com/googleapis/python-genai/blob/ea7aaf659be334c2754b8faecf1836690e8cadfc/google/genai/_api_client.py).

Upstream sources may evolve independently of these pinned references. Follow the small connection
checks with non-sensitive text-only and image tasks on each account before relying on automation.
