# API Breaking-Change Assistant 🛡️

**An autonomous AI agent standing between your backend code and a production meltdown.**

It intercepts OpenAPI specifications, dissects them for hidden breaking changes, and tells you exactly how your existing clients will crash *before* you even hit merge. No more 3 AM PagerDuty alerts.

Built as the final project for the **Google Cloud & Agentic AI Summer School**
at POLITEHNICA Bucharest (July–August 2026).

---

## The problem

Every backend team ships production-killing API changes by accident. Not from
carelessness — the diff between two specifications is hundreds of lines of
mostly irrelevant JSON/YAML noise. Nobody has the time to read it perfectly before every deployment.

Some of the most catastrophic changes are one-word edits in Java:

```java
@RequestParam(required = false) Category category; // fine
@RequestParam(required = true)  Category category;  // every existing client gets 400 Bad Request
```

```java
private Double price;        // clients deserialise fine
private BigDecimal price;    // typed clients fail
```

A textual diff shows both. Neither looks alarming. Both take down production.

## What it does

The assistant compares two specification versions and returns a verdict per
change, grouped by root cause, with the concrete runtime failure each one
causes and how to migrate.

```
You:  Compare openapi-v1.json with openapi-v2.json. Can I upgrade safely?

Agent: The upgrade is NOT compatible. 17 breaking changes.

       1. DELETE /api/products/{id} was removed  (ENDPOINT_REMOVED)
          Any client calling it receives 404 immediately after deploy.

       2. 'description' removed from Product     (RESPONSE_FIELD_REMOVED)
          Affects 4 endpoints. Clients reading it get null, then fail
          later with a NullPointerException far from the real cause.
       ...
```

## The core design decision

**Python decides the verdict. Gemini only explains it.**

The comparison rules are deterministic code: an enum value was removed or it
wasn't, a field disappeared or it didn't. There is no room for a model to be
creative, and no reason to let it. Every verdict is reproducible and covered
by a unit test.

What the model adds is the part code cannot do: turning 17 mechanical
findings into 5 root causes, explaining what a client actually experiences at
runtime, and citing the rule that justifies the call.

This split is enforced in the system prompt and is the reason the output can
be trusted.

## How it works

```
                LOCAL / CLOUD RUN                    GOOGLE CLOUD

  User
   │
   ▼
  ADK Agent ──────────────────────────────────────►  Gemini 2.5 Flash
   │  ▲                                                 (Vertex AI)
   │  │                                                      │
   │  └──────────────── tool result ◄─────── requests tool ───┘
   ▼
  Tools
   ├── list_api_versions       ─┐
   ├── compare_api_versions     │
   ├── list_documents           ├──►  KnowledgeProvider  ──►  Cloud Storage
   ├── read_document            │           │                  ├── openapi-v*.json
   └── search_documents        ─┘           └── local files     └── *.md rules
```

The `KnowledgeProvider` abstraction means the same tools read from local
files during development and from Cloud Storage in production. Switching
between them is one line in `.env` — no code changes.

### The comparison pipeline

Raw specifications cannot be compared directly: schemas hide behind `$ref`,
the type is split across `type` and `format`, and one schema is reused by
many endpoints. So the comparison runs in two stages.

**1. Normalisation** (`app/normalizer.py`) resolves every `$ref`, flattens
nested objects into dotted paths, and rebuilds each operation as a flat
structure keyed by `METHOD PATH`:

Two details matter here. The key is method *and* path, because removing
`DELETE /api/products/{id}` leaves the path in place — comparing paths alone
misses it entirely. And the type combines `type` with `format`, because
`Double → BigDecimal` changes only the format.

**2. Comparison** (`app/comparator.py`) applies the rules to that flat
structure. The governing principle:

> Requests may become **more permissive**. Responses may become **richer**.
> The opposite direction is breaking.

A client sends requests and reads responses. Loosening what the server
accepts cannot break a caller already sending valid data. Adding fields to a
response cannot break a caller that ignores unknown properties. Tightening a
request or shrinking a response breaks both.

## Rules

| Rule | Severity | Why |
|---|---|---|
| `ENDPOINT_REMOVED` | BREAKING | 404 for every existing caller |
| `PARAM_NOW_REQUIRED` | BREAKING | 400 for callers that omitted it |
| `PARAM_ADDED_REQUIRED` | BREAKING | no existing client sends it |
| `PARAM_TYPE_CHANGED` | BREAKING | deserialisation fails |
| `PARAM_ENUM_VALUE_REMOVED` | BREAKING | previously valid value rejected |
| `REQUEST_FIELD_REMOVED` | BREAKING | client intent silently discarded |
| `REQUEST_FIELD_TYPE_CHANGED` | BREAKING | payload rejected |
| `RESPONSE_FIELD_REMOVED` | BREAKING | client reads null, fails later |
| `RESPONSE_FIELD_TYPE_CHANGED` | BREAKING | client model no longer matches |
| `RESPONSE_STATUS_REMOVED` | BREAKING | status branches fall through |
| `RESPONSE_ENUM_VALUE_ADDED` | WARNING | exhaustive switches throw at runtime |
| `ENDPOINT_ADDED` | SAFE | nobody calls it yet |
| `PARAM_ADDED_OPTIONAL` | SAFE | no obligation added |
| `PARAM_NOW_OPTIONAL` | SAFE | constraint relaxed |
| `RESPONSE_FIELD_ADDED` | SAFE | tolerant clients ignore it |
| `REQUEST_ENUM_VALUE_ADDED` | SAFE | server accepts more |

The same change can land on different sides of the line depending on
direction. Adding `BOOKS` back to an enum is SAFE on the request (the server
now accepts more) but a WARNING on the response — a client with an exhaustive
`switch` or a bare `Enum.valueOf` throws the first time that value appears in
production data, possibly weeks after deploy.

## Demo

Three specification versions are included, generated from a real Spring Boot
mock API by changing the Java code and regenerating the spec.

| Comparison | Result |
|---|---|
| v1 → v2 | 17 BREAKING, 11 SAFE — upgrade blocked |
| v2 → v3 | 0 BREAKING, 5 WARNING, 13 SAFE — safe to upgrade |

![Version listing and v2 to v3 comparison](docs/demo-v2-v3.png)

The agent calls `list_api_versions`, then `compare_api_versions`, then
answers. Tool calls are visible in the ADK web interface.

![v1 to v2 comparison](docs/demo-v1-v2.png)

Seventeen findings, grouped into five root causes, each with the rule
identifier and the concrete client impact.

![Migration recommendations](docs/demo-recommendations.png)

## Tech stack

| Layer | Technology |
|---|---|
| Agent framework | Google Agent Development Kit (ADK) |
| Model | Gemini 2.5 Flash via Vertex AI |
| Language | Python 3.11 |
| Knowledge storage | Google Cloud Storage |
| Runtime | Cloud Run (serverless containers) |
| Container registry | Artifact Registry |
| Infrastructure as code | Terraform |
| Test API | Spring Boot 3 + springdoc-openapi |
| Auth | Application Default Credentials / service account |

## Project structure

```
.
├── api-diff-python/        # The core Python AI Assistant
│   ├── app/                # Application code (agent, tools, comparator rules)
│   ├── knowledge/          # Local knowledge base (OpenAPI specs & Markdown rules)
│   ├── scripts/            # Helper scripts (upload to GCS, local verify)
│   ├── tests/              # Unit tests covering the comparison rules
│   ├── Dockerfile
│   └── main.py             # Local demo entrypoint
│
├── api-mock/               # Java Spring Boot application generating the specs
│   └── src/main/java/      # Controller & entity classes modified to trigger API changes
│
├── docs/                   # Documentation assets and screenshots
│
├── specs/                  # Raw/exported OpenAPI specifications
│
└── terraform/              # Infrastructure as Code (IaC)
    # Contains definitions for the GCS Bucket, IAM Roles, Service Accounts, 
    # and Cloud Run service to deploy the agent reproducibly.
```

## Running locally

```bash
python -m venv .venv
source .venv/bin/activate          # Windows: .venv\Scripts\activate
pip install -r requirements.txt

cp .env.example .env               # KNOWLEDGE_SOURCE=local
```

Then, in order — each step adds exactly one variable, so a failure has one
possible cause:

```bash
python -m unittest discover -s tests -v   # 1. rules only
python main.py                            # 2. tools, no model
python scripts/verify_local_setup.py      # 3. full local wiring
adk web --port 8000                       # 4. with Gemini
```

Steps 1–3 make no network calls. Step 4 needs `gcloud auth
application-default login` and a project with the Vertex AI API enabled.

Comparing two specifications without the agent at all:

```bash
python -m app.comparator knowledge/openapi-v1.json knowledge/openapi-v2.json
```

## Deployment

The container runs under a **service account**, not under your own
credentials. The code is identical; only the ambient identity changes. Grant
its permissions before the first deploy, or the agent starts and then fails
on its first Gemini call.

```bash
export PROJECT_ID=$(gcloud config get-value project)
export BUCKET_NAME="${PROJECT_ID}-api-diff-kb"
export REGION=europe-central2

# knowledge bucket
gcloud storage buckets create "gs://${BUCKET_NAME}" \
  --location=$REGION --uniform-bucket-level-access
python scripts/upload_knowledge.py

# runtime identity
gcloud iam service-accounts create api-diff-runner
export SA="api-diff-runner@${PROJECT_ID}.iam.gserviceaccount.com"

gcloud projects add-iam-policy-binding $PROJECT_ID \
  --member="serviceAccount:${SA}" --role="roles/aiplatform.user"
gcloud storage buckets add-iam-policy-binding "gs://${BUCKET_NAME}" \
  --member="serviceAccount:${SA}" --role="roles/storage.objectViewer"

# image
export IMAGE="${REGION}-docker.pkg.dev/${PROJECT_ID}/cloud-run-source-deploy/api-diff-assistant:v1"
gcloud auth configure-docker ${REGION}-docker.pkg.dev
docker build -t $IMAGE .
docker push $IMAGE

# service
gcloud run deploy api-diff-assistant \
  --image $IMAGE --region $REGION --allow-unauthenticated \
  --service-account $SA \
  --set-env-vars "GOOGLE_CLOUD_PROJECT=${PROJECT_ID},GOOGLE_CLOUD_LOCATION=global,GOOGLE_GENAI_USE_VERTEXAI=True,KNOWLEDGE_SOURCE=cloud,KNOWLEDGE_BUCKET=${BUCKET_NAME}"
```

`.env` never enters the image — it is in `.dockerignore`, and configuration
arrives through `--set-env-vars`. `load_dotenv()` finds no file inside the
container and silently does nothing, so `os.getenv` reads the real
environment. That is why no code changes between local and cloud.

`terraform/` contains the same infrastructure as code. It was written after
the manual deployment, so it is a reproducible description rather than the
mechanism that created the running service.

## Workflow

Three things change independently, which is the practical payoff of keeping
the knowledge base out of the image:

| What changed | Where it lives | How to update | Time |
|---|---|---|---|
| Specifications, rule documents | Cloud Storage | `python scripts/upload_knowledge.py` | seconds |
| Configuration | Cloud Run env vars | `gcloud run services update` | ~30 s |
| Python code | container image | build → push → deploy | ~3 min |

Adding a new API version needs no rebuild and no redeploy:

```bash
# with the Spring Boot mock API running
curl http://localhost:8080/v3/api-docs > knowledge/openapi-v4.json
python scripts/upload_knowledge.py
```

Reload the service and `list_api_versions` returns it immediately.

Code changes use incremental tags (`:v1`, `:v2`), never `:latest`, so
rolling back is a redeploy with the previous tag.

### Infrastructure as Code (Terraform)

While the manual `gcloud` commands above explain exactly what is happening, this project also includes a complete Terraform setup for reproducible deployments.

The `terraform/` directory automatically provisions:
1. **Google Cloud Storage Bucket** for the knowledge base.
2. **Service Account** (`api-diff-runner`) with strictly scoped IAM roles (`roles/aiplatform.user` and `roles/storage.objectViewer`).
3. **Cloud Run Service** hosting the Python agent, automatically injecting the required environment variables.

## Testing

```bash
python -m unittest discover -s tests -v
```

Each of the seven changes planted in the Java mock API between v1 and v2 has
an assertion, plus sanity checks: comparing a specification with itself
returns no findings, and reversing the comparison inverts the verdicts. The
rules are verified, not merely demonstrated.

## Deliberate scope limits

- Authentication and security scheme changes are not compared
- Header parameters and pagination behaviour are not compared
- One schema change is reported once per affected endpoint rather than
  deduplicated — each occurrence is a real place a client can break, and
  different clients call different endpoints. Grouping is the model's job

The last limitation is the important one: **semantic changes with an
unchanged schema are undetectable**. If `price` switches from euros to cents,
both versions say `number`. No specification comparison can catch that. Only
a changelog written by a human can.
