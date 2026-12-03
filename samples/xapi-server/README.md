# xAPI server

This sample demonstrates how the xAPI model can be used in applications that receive xAPI statements, retrieve Agent and Activity information, and store state and profile documents. The teaching example implements a subset of xAPI.

## Lombok Usage

This sample uses [Project Lombok](https://projectlombok.org/) to reduce boilerplate code in the `StatementEntity` class. The `@Getter` and `@NoArgsConstructor` annotations generate getters and the constructor JPA uses to load the entity.

If you're using an IDE, you may need to install the Lombok plugin and enable annotation processing for proper IDE support.

## Running the Server

The server can be run with the following command:

```bash
# From the repository root, with JDK 25 and authentication configured below
./mvnw -pl samples/xapi-server -am install -DskipTests
./mvnw -pl samples/xapi-server spring-boot:run
```

You can test the server with the following command:

```bash
curl 'http://localhost:8080/xapi/statements' \
--user "$LRS_USERNAME" \
--header 'Content-Type: application/json' \
--header 'X-Experience-API-Version: 1.0.3' \
--data-raw '{
    "id": "da415905-dcd8-4421-b4ba-bc885dfbf28c",
    "actor": {
        "objectType": "Agent",
        "name": "A N Other",
        "mbox": "mailto:another@example.com"
    },
    "object": {
        "objectType": "Activity",
        "id": "https://example.com/activity/simplestatement",
        "definition": {
            "name": {
                "en": "Simple Statement"
            }
        }
    }
}'
```

## Authentication

GET and HEAD `/xapi/about` and valid CORS preflights are public. All other xAPI
requests require valid credentials on every request. With neither authentication
method configured, only About can serve xAPI data. After the version and CSRF
checks, missing or invalid credentials return `401 Unauthorized`. Use HTTPS
outside local development.

Configure Basic users with BCrypt hashes through external Spring Boot
configuration. For example, set these environment variables after securely
supplying `LRS_USERNAME` and `LRS_PASSWORD_HASH` in your environment.

```bash
export XAPI_SECURITY_BASIC_USERS_0_USERNAME="$LRS_USERNAME"
export XAPI_SECURITY_BASIC_USERS_0_PASSWORDHASH="$LRS_PASSWORD_HASH"
```

Use successive indexes for additional users. Generate each hash with a BCrypt
tool such as `htpasswd -nBC 12 "$LRS_USERNAME"` and supply the hash portion
after the colon. Keep passwords and hashes in secret storage and omit
Authorization headers and alternate request bodies from request logs.
The curl Basic examples prompt for the plaintext password.

Set `xapi.security.basic.matches-cache-enabled=true` to opt in to caching
successful Basic BCrypt checks for loaded accounts. Unknown usernames still
trigger Spring Security's uncached dummy BCrypt check. Entries expire 30 seconds
after verification, and the cache holds up to 1,000 entries. Each entry is keyed
by an HMAC of the presented password and current stored hash using a random JVM
secret. A memory snapshot containing the secret, a live entry, and its stored
hash can make offline password guesses much cheaper than checking BCrypt.

To accept SSO-issued JWT access tokens, configure both
`xapi.security.jwt.issuer-uri` and `xapi.security.jwt.audience`. Their environment
variables are `XAPI_SECURITY_JWT_ISSUERURI` and `XAPI_SECURITY_JWT_AUDIENCE`.
Set the issuer to the exact issuer URI published by your identity provider and
use an audience dedicated to the LRS API. Send the token in
`Authorization: Bearer <access-token>`. The resource server discovers the
signing keys from the configured issuer on the first bearer request. It verifies
the RS256 signature, issuer, audience, required expiration, and any not-before
claim. The token must also have a nonblank subject. Basic and bearer can be
configured together.

After validating a submitted statement and any signature, the LRS assigns its
`authority` from the authenticated client on both PUT and POST. Each authority
is an Agent with one account identifier. For Basic, the account name is the
configured username and the home page defaults to `urn:xapi:sample-lrs:basic`.
Set `xapi.security.basic.account-home-page` to a stable absolute URI to identify
your own Basic account namespace. For bearer tokens, the account home page is
the token issuer and its name is the subject.

## Browser access (CORS)

To let a Storyline course call the LRS directly from the browser, set
`xapi.security.cors.allowed-origins` to the exact origins serving the course
HTML. The list can be set in external `application.properties`.

```properties
xapi.security.cors.allowed-origins=https://lms.example.com,https://courses.example-cdn.com
```

The equivalent environment variable accepts the same comma-separated list.

```bash
export XAPI_SECURITY_CORS_ALLOWEDORIGINS=https://lms.example.com,https://courses.example-cdn.com
```

Use the scheme, hostname, and any non-default port of the page running the
course. If the LMS portal embeds a course served by a CDN, configure the CDN
origin. Omit paths and trailing slashes. Wildcards and the literal `null`
origin are rejected. The list defaults to empty, so cross-origin access to
`/xapi/**` is opt-in.

Preflights from allowed origins do not require Authorization or an xAPI version.
Actual requests still require the usual version, authentication and CSRF checks.
Browser-managed cross-origin credentials are disabled. Supply Authorization
explicitly, either as an HTTP header or in the alternate request form. For
Storyline-style alternate writes, the form can carry both Authorization and
the xAPI version without a CSRF token.

## Statement ingestion

Both ingestion modes validate the complete request, including attachments and
signatures, before accepting any part of it. PUT returns `204 No Content`.
POST returns `200 OK` with all IDs in request order, including generated IDs
and IDs already recorded. Repeating a supplied ID in the same POST returns
`400 Bad Request` for the whole batch.

Statement IDs use first-write-wins semantics. If an accepted statement's ID
already exists, the LRS logs the ID, skips that statement, and continues with the
rest of the batch. The original document, stored timestamp, attachments and
resource metadata are preserved. Silently skipping a statement with different
content deliberately departs from xAPI 1.0.3's SHOULD recommendation to compare
the statements and return `409 Conflict` on a mismatch.
[PUT requirement](https://github.com/adlnet/xAPI-Spec/blob/1.0.3/xAPI-Communication.md#2.1.1.s2.b3) · [POST requirement](https://github.com/adlnet/xAPI-Spec/blob/1.0.3/xAPI-Communication.md#2.1.2.s2.b5)

### Immediate mode

Immediate mode is the default and makes a statement queryable before returning
success. The following properties select it explicitly and preserve data across
restarts for a single sample server.

```properties
xapi.ingestion.mode=immediate
spring.datasource.url=jdbc:h2:file:./data/lrs
spring.jpa.hibernate.ddl-auto=update
```

Without an explicit data source, the sample uses transient in-memory H2.

### FIFO mode with separate API and worker processes

FIFO success means the complete batch has been committed to a durable database
inbox. Statements become queryable after the worker commits them. A GET by ID
can return `404 Not Found` between acceptance and processing. The API does not
look up existing IDs during acceptance. The worker checks them when processing
the head batch.

Run a file-backed H2 TCP server and point each API and worker process at the same
database. Create the database first with H2 Shell using a local file URL such as
`jdbc:h2:file:/var/lib/xapi/lrs` and supply database credentials. Close the Shell,
then start the TCP server on the database host.

```bash
java -cp "$H2_JAR" org.h2.tools.Server -tcp -tcpPort 9092 -baseDir /var/lib/xapi
```

Use the H2 version from the sample's Maven dependencies. The example uses
loopback access to H2. For deployments across hosts, configure H2 TCP access
on a private network and use TLS. Place the database files on persistent storage.
FIFO startup requires a file-backed H2 database and sets its write delay to zero,
so the configured database user needs permission to initialize the inbox and set
the write delay.

Use these shared properties for both process types. Supply the same database
credentials to both via `SPRING_DATASOURCE_USERNAME` and
`SPRING_DATASOURCE_PASSWORD`.

```properties
spring.datasource.url=jdbc:h2:tcp://127.0.0.1:9092/./lrs
spring.jpa.hibernate.ddl-auto=validate
xapi.ingestion.mode=fifo
```

On a new database, bootstrap the JPA tables with one API process using
`spring.jpa.hibernate.ddl-auto=update` before starting replicas with `validate`.
Set the API's authentication properties as described above. Add the following
role-specific properties to the shared configuration.

| Property | API process | Worker process |
| --- | --- | --- |
| `spring.main.web-application-type` | `servlet` | `none` |
| `spring.main.keep-alive` | default | `true` |
| `xapi.ingestion.worker.enabled` | `false` (default) | `true` |
| `xapi.ingestion.worker.poll-interval` | unused | `100ms` (default) |
| `xapi.ingestion.watermark-refresh-interval` | `250ms` (default) | unused |

For example, put the shared and role-specific properties into `api.properties`
and `worker.properties`, then start the sample from separate processes.

```bash
java -jar "$LRS_JAR" --spring.config.additional-location=file:./api.properties
java -jar "$LRS_JAR" --spring.config.additional-location=file:./worker.properties
```

Use `./mvnw -pl samples/xapi-server package spring-boot:repackage -DskipTests`
after the build in [Running the Server](#running-the-server) to produce the
executable jar.

API replicas assign one stored timestamp per batch in durable acceptance order.
Worker replicas compete for a database lock, so only one of them processes the
head at a time. A successful worker transaction commits the statements,
attachments and resource metadata, removes the batch, and advances the
watermark. A failure rolls everything back and leaves the head for retry,
holding back later batches and the watermark until the failure is resolved.
An idle worker advances the watermark under the same ordering so it stays
current without moving past an accepted batch.

Run a single ingestion mode per database. When switching to immediate mode,
stop FIFO producers and drain the inbox before stopping workers.

## Statement query parameters

Statement requests reject unknown or incorrectly capitalised parameter names with
`400 Bad Request`. GET and HEAD requests using `statementId` or `voidedStatementId`
may only combine that identifier with `format` and `attachments`; the two
identifier parameters cannot be combined. PUT accepts only `statementId`, and
statement POST requests accept no query parameters.

JSON statement lists support `agent`, `verb`, `activity`, `registration`,
`since`, and `until`. Filters combine with AND. The agent filter matches an
Agent or Identified Group by identifier in the statement's actor or object, and
can match an Agent in a Group's members. The activity filter matches an Activity
object. Set `related_agents=true` to also match authority, instructor, team,
and the relevant actor, object and context fields in a SubStatement. Set
`related_activities=true` to match context activities and any Activity object or
context activity in a SubStatement. The flags broaden their corresponding
filters when those filters are supplied. The time filters use the LRS-assigned
`stored` timestamp, with `since` exclusive and `until` inclusive.

A statement with a `StatementRef` object can satisfy each non-time filter
through its target, recursively, even when the target is voided. References in
Context do not affect matching. Time bounds, ordering, limits and continuation
cursors always apply to the referring statement. Visibility and filters are
applied in the repository before selecting a page.

Lists are newest first by default. Set `ascending=true` for oldest first.
Statement IDs break ties in the same sort direction. The server returns up to 10
statements per page when `limit` is omitted, zero, or greater than 10. To continue,
follow the relative `more` link as returned. It includes the original query
parameters and a cursor with the last returned statement's `stored` timestamp
and ID. An empty `more` string marks the final page, and queries with no matches
return an empty `statements` array.

Large filters can make a `more` link exceed the HTTP server's request size
limit, even if the original query succeeds through alternate POST syntax. This
can happen when an `agent` filter includes a Group with many members. For an
Identified Group filter, send the Group's `objectType` and identifier to keep the
link short.

PUT and POST statements with verb `http://adlnet.gov/expapi/verbs/voided` and a
`StatementRef` object void their target. The target's stored document is preserved;
its voided status is derived from stored voiding statements. Targets may arrive
before or after their voiding statements, including in the same POST batch.
Voiding statements cannot themselves be voided and remain available in ordinary
retrieval.

Ordinary `statementId` lookups and lists exclude voided statements. Retrieve a
voided target with `voidedStatementId`; it returns 404 if the target is missing
or is not voided. Single-ID lookups return only the requested statement.

Single lookups and lists support `format=exact` (the default), `format=ids`, and
`format=canonical`. The IDs format reduces Agents, Groups, Activities and Verbs
to their identifiers, including member identifiers for anonymous Groups.
Canonical format uses Activity definitions and Verb displays learned from
committed statements. Each language map selects a single entry using
`Accept-Language`, falling back to its first available entry when there is no
match. Send the same header when following `more` to keep the same language
preferences across pages. Both projections retain attachment metadata and any
requested binary parts.

After validation, a new statement with an omitted `timestamp` receives the
same value as `stored`. The LRS preserves a supplied timestamp.

## Multipart attachments and signed statements

Statement PUT and POST accept `application/json` and `multipart/mixed`. A
multipart request starts with an `application/json` part containing one
statement (PUT) or one statement or an array (POST). Each subsequent part carries
the original attachment bytes, `X-Experience-API-Hash` and
`Content-Transfer-Encoding: binary`. Supplied Content-Type, Content-Length and
Content-Location headers must agree with the attachment metadata. SHA-256,
SHA-384 and SHA-512 digests are supported. Parts match references by digest,
including shared attachments and attachments on SubStatements.

An attachment without supplied bytes requires a `fileUrl`. The sample preserves
that metadata and does not fetch remote content. Unreferenced parts, missing
bytes, malformed multipart bodies, and inconsistent digests, lengths or headers
return 400. The multipart parser accepts at most 100 parts, 10 KiB of headers per
part and 64 MiB per request. The complete batch is validated before acceptance. Statements and their bytes
become queryable in the same database transaction.

Attachment writes use H2's atomic `MERGE` by digest, so concurrent uploads sharing
a new attachment can both commit. Digests are written in a consistent order to
avoid conflicting lock orders across batches. Another database requires an
equivalent atomic upsert in the statement transaction.

Add `attachments=true` to ordinary or voided ID lookup or list requests to get
`multipart/mixed`. Its first part contains the JSON statement or StatementResult,
including the `more` link. Later parts include stored bytes once per digest.
Follow `more` unchanged to keep requesting attachments on subsequent pages.
Omitting `attachments`, or setting it to `false`, returns JSON metadata only.

The usage type `http://adlnet.gov/expapi/attachments/signature` requires supplied
`application/octet-stream` bytes containing a compact JWS. The sample accepts
RS256, RS384 and RS512, validates the payload as a complete statement, and
compares it with the submitted statement using the xAPI 1.0.3 logical comparison
rules. Meaningful actor, object, result and context changes are rejected. LRS
assigned fields, Activity definitions, Verb displays and attachments are comparison
exceptions; Group member ordering and equivalent number representations do not
change the comparison. Signature bytes are returned unchanged with attachments.

When the protected header includes `x5c`, JJWT verifies the signature against
the signing certificate. As permitted by xAPI 1.0.3, signatures without `x5c`
receive structure and payload validation. Certificate chain trust, certificate
expiry and signer authentication are outside this sample's scope; accepting a
statement does not establish the signer's identity.

## JSON persistence

The sample uses Spring Boot's auto-configured Jackson 3 mapper for HTTP and the
xAPI validation modules. Statement documents are stored as Jackson 3 `JsonNode`
values through Hypersistence Utils `hypersistence-utils-hibernate-73:3.16.0`,
matching Boot's Hibernate 7.4 line. No separate Jackson 2 mapper is required.
The sample stores the fields used for list queries alongside the statement JSON.
It indexes stored time and statement ID for paging, and records identities for
both basic and related filters. For a retained H2 database, allow Hibernate to
update the schema on upgrade (for example, set `spring.jpa.hibernate.ddl-auto=update`).
The sample builds missing related identities and Verb observations from
existing statement documents during startup. Statement writes with overlapping
IDs are serialized through commit within the sample's single application
instance.

## Conformance progress

The **Example LRS conformance** GitHub Actions workflow runs the
[ADL LRS conformance test suite](https://github.com/adlnet/lrs-conformance-test-suite)
against this sample using xAPI **1.0.3**, matching the project's client. It runs
for relevant pull requests and pushes to `main`, and can also be started manually
from the Actions tab once the workflow is on `main`.

Each run starts a new server with an in-memory H2 database, strict validation
and a disposable Basic test account scoped to that run.
The workflow summary shows **Passed: X · Failed: Y**. Conformance failures are
informational while this example works towards compliance. Build, startup,
timeout and runner/report errors still fail the workflow. Tests that are pending
or blocked by failed setup hooks are reported separately as **Not run**, so they
are not mistaken for passes. No tests are filtered out and bail is disabled.

Download the `lrs-conformance-results` artefact for the detailed ADL JSON result
log, runner output and server log. Results are retained for 14 days. The workflow
pins the upstream suite to a commit; update that reference deliberately when
changing the baseline. Upstream does not provide a dependency lockfile, so its npm
dependency resolution can still change between runs.

## Activity state

The State Resource is available at `/xapi/activities/state`:

| Method | With `stateId` | Without `stateId` |
| --- | --- | --- |
| PUT | Create or replace a document | Not supported |
| POST | Create or merge a JSON object | Not supported |
| GET | Retrieve a document | List state ids, optionally filtered by `since` |
| DELETE | Delete a document | Delete all documents in the context |

Every request requires `activityId` (an absolute IRI) and `agent` (a JSON Agent with one identifier). `registration` is an optional UUID. Agent names, JSON property order and the optional `objectType` do not affect identity.

Single-document operations address the activity, agent, optional registration and state id. An omitted or empty `registration` defaults to the nil UUID (`00000000-0000-0000-0000-000000000000`), which is reserved for the unregistered context. Explicit nil and omission address the same context for every operation, including listing and bulk deletion; registered documents are unaffected. This follows the interpretation discussed in [xAPI-Spec issue #1086](https://github.com/adlnet/xAPI-Spec/issues/1086#issuecomment-471997823). The `since` filter returns ids modified strictly after the supplied timestamp.

PUT accepts arbitrary bytes and preserves the Content-Type, defaulting to `application/octet-stream` if it is omitted. POST requires JSON objects with Content-Type `application/json` and merges top-level properties, replacing nested objects as whole values. Invalid merges return 400 without changing the existing document.

For example, store a document and retrieve it:

```bash
curl --user "$LRS_USERNAME" --request PUT 'http://localhost:8080/xapi/activities/state?activityId=https%3A%2F%2Fexample.com%2Factivity&agent=%7B%22mbox%22%3A%22mailto%3Alearner%40example.com%22%7D&stateId=progress' \
  --header 'X-Experience-API-Version: 1.0.3' \
  --header 'Content-Type: application/json' \
  --data-raw '{"page":1}'

curl --user "$LRS_USERNAME" --get 'http://localhost:8080/xapi/activities/state' \
  --header 'X-Experience-API-Version: 1.0.3' \
  --data-urlencode 'activityId=https://example.com/activity' \
  --data-urlencode 'agent={"mbox":"mailto:learner@example.com"}' \
  --data-urlencode 'stateId=progress'
```

GET responses include a quoted SHA-1 ETag and Last-Modified metadata when documents exist. PUT, POST and single-document DELETE accept optional `If-Match` and `If-None-Match` headers, returning 412 when the precondition fails. State writes do not require these headers. JPA optimistic locking prevents concurrent updates from silently overwriting one another; clients should retrieve the current document and retry after a conflict.

Documents use the same H2/JPA storage as the statement sample. The default embedded H2 database is transient, so documents are lost when the application stops. Cross-instance creation conflicts and full xAPI conformance remain outside the scope of this example.

State documents use a composite primary key of activity/agent scope, registration UUID and state id. All key columns are non-null. State ids use H2's unbounded `VARCHAR` rather than a LOB so they can participate in the key without imposing a 255-character limit. Other database engines may require a different mapping for long indexed identifiers.

## Activity and Agent profiles

`/xapi/activities/profile` requires an absolute `activityId` IRI.
`/xapi/agents/profile` requires a JSON `agent` with one inverse functional
identifier. Agent names, property order and the optional `objectType` do not
affect identity. Profiles can be created before the activity or Agent appears
in a statement.

GET and HEAD use `profileId` to address a document. Omit `profileId` to list
profile ids in the scope. Add `since` to list only ids modified strictly after
that timestamp. Both methods return a quoted ETag and include Last-Modified
when a matching document exists. HEAD returns the headers only.

PUT, POST and DELETE require `profileId` and return 204 on success. PUT replaces
the bytes and media type. POST creates a missing document or shallow-merges an
existing `application/json` object with another JSON object.

Use `If-None-Match: *` to create with PUT and `If-Match` with the current ETag to
replace. A PUT without either header returns 400 for a missing document or 409
with instructions to fetch the current ETag for an existing document. A failed
precondition returns 412. POST and DELETE also honor supplied preconditions.

## Agent and Activity resources

GET and HEAD `/xapi/agents` require a JSON `agent` with exactly one inverse
functional identifier, using the same validation and identity rules as Agent
Profiles. The response is a `Person` with array-valued properties containing the
supplied Agent information and deduplicated names observed for that identifier.
An unknown Agent also receives `200 OK` with the information from the request.

GET and HEAD `/xapi/activities` require an absolute `activityId` IRI. The response
contains that Activity's definition from committed statements. Names and
descriptions merge by language across writes; later values replace earlier
values for the same language. An unknown Activity, or one without a definition,
receives `200 OK` with its requested ID.

Resource metadata is persisted in the same transaction as each statement,
including Agents and Activities in groups, context and SubStatements. Original
statement documents remain unchanged. Canonical statement formatting uses the
same Activity definition resolver.
Missing or invalid resource parameters return `400 Bad Request`. HEAD returns the
corresponding GET status and headers with an empty body.

## About and versioning

`GET /xapi/about` returns `{"version":["1.0.3"]}`. HEAD returns the same status
and headers with an empty body. Both work regardless of the request version
header.

Other xAPI requests require `X-Experience-API-Version`. Use `1.0.3`, the
`1.0` alias for `1.0.0`, or a numeric `1.0.x` release version, including
later patch releases. A missing, malformed, or unsupported version returns
`400 Bad Request`.

A servlet filter adds `X-Experience-API-Version: 1.0.3` to responses under `/xapi`, including errors. Statement Resource responses also include `X-Experience-API-Consistent-Through`, an ISO 8601 timestamp before which all stored statements are available for retrieval.

The filter snapshots the timestamp before handling each request, including
requests that return errors. In immediate mode, the single-instance tracker
covers writes from timestamp assignment through transaction completion and
advances with the clock when idle.

In FIFO mode, each API replica loads the committed watermark at startup and
refreshes it in the background. Requests read only the local cache. A failed
refresh leaves the last known safe value in place. The sample uses one database
for reads and writes. If you add read-replica routing, source the API's
watermark refresh from the same replica serving its statement GETs.

## Alternate request syntax

The xAPI 1.0 alternate syntax is translated by `AlternateRequestSyntaxFilter`
before controller handling. Send an HTTP POST with only `method` in the query
string. Put the resource parameters in the URL-encoded form body, and supply any
request content in the `content` field as a UTF-8 string:

```bash
curl 'http://localhost:8080/xapi/statements?method=GET' \
  --data-urlencode "Authorization=Bearer $LRS_ACCESS_TOKEN" \
  --data-urlencode 'statementId=da415905-dcd8-4421-b4ba-bc885dfbf28c' \
  --data-urlencode 'X-Experience-API-Version=1.0.3'
```

The form fields `Authorization`, `X-Experience-API-Version`, `Content-Type`,
`Content-Length`, `If-Match` and `If-None-Match` become request headers. The inner
content type defaults to JSON; the decoded content length is calculated in UTF-8
bytes and a supplied inner length must match. Other form fields become resource
parameters. The translated Authorization and version headers are processed before
the controllers handle the request. A decoded header value containing a carriage
return, line feed or NUL character returns `400 Bad Request`. Binary attachments
are not supported by this syntax.

For alternate writes using Basic authentication, include `Authorization` in the
form or send `X-Experience-API-Version` as an HTTP header. A write with only a form
version and an HTTP Basic header returns `403 Forbidden` unless it passes CSRF
validation. A browser can attach cached Basic credentials to a cross-site form
submission.
