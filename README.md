# xAPI Java [![CodeQL](https://github.com/BerryCloud/xapi-java/actions/workflows/codeql.yml/badge.svg)](https://github.com/BerryCloud/xapi-java/actions/workflows/codeql.yml) [![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=BerryCloud_xapi-java&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=BerryCloud_xapi-java)

xAPI Java helps you to create applications that send or receive xAPI [Statements](https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Data.md#statements) or [Documents](https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Data.md#10-documents).

There are two projects in this [Monorepo](https://en.wikipedia.org/wiki/Monorepo), xAPI Client and xAPI Model.

Both the xAPI Client and xAPI Model use a [fluent interface](https://en.wikipedia.org/wiki/Fluent_interface). Objects are [immutable](https://en.wikipedia.org/wiki/Immutable_object).

## Requirements

xAPI Java requires **Java 25 or newer**. See [CONTRIBUTING.md](CONTRIBUTING.md#prerequisites) for detailed installation instructions.

### Version Compatibility

- **Version 2.x** - Requires Java 25 or newer
- **Version 1.x** - Requires Java 17 or newer

If you need to use Java 17, please use version 1.x of xAPI Java.

## xAPI Java Client

The xAPI Java Client can be used by learning record providers (LRP) to communicate with learning record stores (LRS) or a system which follows the LRS requirements of one or more of the xAPI resources.

### Getting started

To use the xAPI Java Client include the appropriate XML in the `dependencies` section of your `pom.xml`, as shown in the following example:

```xml
<project>
    <modelVersion>4.0.0</modelVersion>
    <artifactId>getting-started</artifactId>
    <!-- ... -->
    <dependencies>
        <!-- ... -->
        <dependency>
            <groupId>dev.learning.xapi</groupId>
            <artifactId>xapi-client</artifactId>
            <version>2.0.3</version>
        </dependency>
    </dependencies>
</project>
```

xAPI Java Client is available in the [Maven Central Repository](https://central.sonatype.com/artifact/dev.learning.xapi/xapi-client/).

### Configuration

The xAPI Java Client has a Spring AutoConfiguration bean which picks up the following properties:

| Property                  | Description                                                                     |
| ------------------------- | ------------------------------------------------------------------------------- |
| xapi.client.baseUrl       | The base url of the LRS endpoint                                                |
| xapi.client.username      | Username for basic authorization header                                         |
| xapi.client.password      | Password for basic authorization header                                         |
| xapi.client.authorization | Authorization header (has precedence over the username and password properties) |

Properties can be set using any [external configuration](https://docs.spring.io/spring-boot/docs/3.0.6/reference/htmlsingle/#features.external-config.files) method supported by Spring Boot.

If you need more specific customization (eg. your LRS needs specific headers, or you want to set the authorization header dynamically) you can create a custom configurer by implementing the `XapiClientConfigurer` interface.

### Advanced Configuration

Plain JSON responses and the JSON part of `multipart/mixed` responses use the same WebClient
JSON codec. The default JSON buffering limit is 256 KiB. Set
`spring.http.codecs.max-in-memory-size` in Spring Boot, or configure
`builder.codecs(c -> c.defaultCodecs().maxInMemorySize(bytes))` when building a client directly.

Multipart statement responses support up to 50 parts, including the JSON part. Binary and text
attachments also have byte limits.
`xapi.client.max-attachment-size` defaults to 1 MiB per attachment part and
`xapi.client.max-total-attachment-size` defaults to 16 MiB across attachment parts in one response.
The per-part limit accepts values from 0 to 2,147,483,647 bytes. Each part counts toward the total
once per matching attachment reference. Unreferenced parts count once. Exceeding a limit raises
a `DecodingException` with a `DataBufferLimitException` as its cause. The direct constructor
`new XapiClient(builder, maxAttachmentBytes, maxTotalAttachmentBytes)` takes both limits in bytes.

```properties
spring.http.codecs.max-in-memory-size=1MB
xapi.client.max-attachment-size=2MB
xapi.client.max-total-attachment-size=8MB
```

### Statement Resource

The xAPI Java Client allows applications to store and fetch xAPI [Statements](https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Data.md#statements).

### Getting a Statement

Example:

```java
var response = client.getStatement(r -> r.id("4df42866-40e7-45b6-bf7c-8d5fccbdccd6")).block();

Statement statement = response.getBody();
```

### Getting a Statement with attachments

Example:

```java
var response = client.getStatement(r -> r.id("4df42866-40e7-45b6-bf7c-8d5fccbdccd6").attachments(true).block();

Statement statement = response.getBody();
```

### Getting Statements

Example:

```java
var response = client.getStatements().block();

StatementResult statementResult = response.getBody();

Statement[] statements = statementResult.getStatements();
```

### Getting the next page of Statements

Example:

```java
var response = client.getStatements().block();

var moreResponse = client.getMoreStatements(r -> r.more(response.getBody().getMore())).block();

StatementResult moreStatementResult = moreResponse.getBody();

Statement[] statements = moreStatementResult.getStatements();
```

### Getting Statements as Iterator (and processing them as a Stream)

`getStatementIterator()` follows pagination links automatically. Creating the iterator and fetching
additional pages can block the calling thread.

Example:

```java
var statements = client.getStatementIterator().block();

// process the first 100 Statements
statements.toStream().limit(100).forEach(s -> {
    // add logic here...
  });
```

### Streaming Statements asynchronously

`getStatementFlux()` returns a Reactor `Flux<Statement>`. It emits statements in LRS response order
and follows the LRS's pagination links when the subscriber needs another page. Use the builder
overload to apply filters to the initial request.

```java
Flux<Statement> statements = client.getStatementFlux(r -> r.verb(Verb.ATTEMPTED)).take(100);
```

Subscribe to the returned publisher or return it from a reactive handler. `take(100)` stops the stream
after the first 100 matching statements and avoids fetching any further pages.

### Posting a Statement

Example:

```java
client.postStatement(
    r -> r.statement(s -> s.agentActor(a -> a.name("A N Other").mbox("mailto:another@example.com"))

        .verb(Verb.ATTEMPTED)

        .activityObject(o -> o.id("https://example.com/activity/simplestatement")
            .definition(d -> d.addName(Locale.ENGLISH, "Simple Statement")))))
    .block();
```

### Posting a Statement with an attachment

Example:

```java
client.postStatement(
    r -> r.statement(s -> s.agentActor(a -> a.name("A N Other").mbox("mailto:another@example.com"))

        .verb(Verb.ATTEMPTED)

        .activityObject(o -> o.id("https://example.com/activity/simplestatement")
            .definition(d -> d.addName(Locale.ENGLISH, "Simple Statement")))

        .addAttachment(a -> a.content("Simple attachment").length(17).contentType("text/plain")
            .usageType(URI.create("https://example.com/attachments/simplestatement"))
            .addDisplay(Locale.ENGLISH, "text attachment"))

    )).block();
```

### Posting a Signed Statement

Example:

```java
client.postStatement(
    r -> r.signedStatement(s -> s.agentActor(a -> a.name("A N Other").mbox("mailto:another@example.com"))

        .verb(Verb.ATTEMPTED)

        .activityObject(o -> o.id("https://example.com/activity/simplestatement")
            .definition(d -> d.addName(Locale.ENGLISH, "Simple Statement"))),

        keyPair.getPrivate()))
    .block();
```

### Posting Statements

Example:

```java
Statement attemptedStatement = Statement.builder()
    .agentActor(a -> a.name("A N Other").mbox("mailto:another@example.com")).verb(Verb.ATTEMPTED)
    .activityObject(o -> o.id("https://example.com/activity/simplestatement")
        .definition(d -> d.addName(Locale.ENGLISH, "Simple Statement")))
    .build();

Statement passedStatement = attemptedStatement.toBuilder().verb(Verb.PASSED).build();

client.postStatements(r -> r.statements(attemptedStatement, passedStatement)).block();
```

### Getting a voided Statement

Example:

```java
var response = client.getVoidedStatement(r -> r.id("4df42866-40e7-45b6-bf7c-8d5fccbdccd6")).block();

Statement voidedStatement = response.getBody();
```

### State Resource

The xAPI Java Client allows applications to store, change, fetch, or delete [state documents](https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#23-state-resource).

#### Getting a state

Example:

```java
var response = client.getState(r -> r.activityId("https://example.com/activity/1")

    .agent(a -> a.name("A N Other").mbox("mailto:another@example.com"))

    .registration("67828e3a-d116-4e18-8af3-2d2c59e27be6")

    .stateId("bookmark"), String.class)

    .block();

String state = response.getBody();
```

#### Posting a state

Example:

```java
client.postState(r -> r.activityId("https://example.com/activity/1")

    .agent(a -> a.name("A N Other").mbox("mailto:another@example.com"))

    .registration("67828e3a-d116-4e18-8af3-2d2c59e27be6")

    .stateId("bookmark")

    .state("Hello World!"))

    .block();
```

#### Putting a state

Example:

```java
client.putState(r -> r.activityId("https://example.com/activity/1")

    .agent(a -> a.name("A N Other").mbox("mailto:another@example.com"))

    .registration("67828e3a-d116-4e18-8af3-2d2c59e27be6")

    .stateId("bookmark")

    .state("Hello World!"))

    .block();
```

#### Deleting a state

Example:

```java
client.deleteState(r -> r.activityId("https://example.com/activity/1")

    .agent(a -> a.name("A N Other").mbox("mailto:another@example.com"))

    .registration("67828e3a-d116-4e18-8af3-2d2c59e27be6")

    .stateId("bookmark"))

    .block();
```

### Samples

The samples folder in this repository contains [sample applications](samples) that use the xAPI client.

## xAPI Model Spring Boot Starter

The xAPI specification has strict rules for API requests/responses formatting. The xAPI Model has inbuilt validation for all of these rules. However, if you plan to use the xAPI Model, you should keep in mind that some activity providers do not fully conform to these rules.

In some cases it may be desirable to turn off some or all of the rules in order to be compatible with a wider range of xAPI activity providers. However, it should be noted that doing this is in violation of the xAPI specification.

The xAPI Model Spring Boot Starter package provides an easy way to turn on/off these validation rules.

### Getting started

To use the xAPI Model Spring Boot Starter include the appropriate XML in the `dependencies` section of your `pom.xml`, as shown in the following example:

```xml
<dependency>
  <groupId>dev.learning.xapi</groupId>
  <artifactId>xapi-model-spring-boot-starter</artifactId>
  <version>2.0.3</version>
</dependency>
```

xAPI Model Spring Boot Starter is available in the [Maven Central Repository](https://central.sonatype.com/artifact/dev.learning.xapi/xapi-model-spring-boot-starter/).

### Configuration

The xAPI Model Spring Boot Starter has a Spring AutoConfiguration bean which picks up the following properties:

| Property                                 | Description                                                                |
| ---------------------------------------- | -------------------------------------------------------------------------- |
| xapi.model.validateJson                  | Fail on trailing JSON tokens                                               |
| xapi.model.validateProperties            | Fail on unknown JSON properties                                            |
| xapi.model.validateNullValues            | Fail on null JSON properties                                               |
| xapi.model.validateLiterals              | Fail on number and boolean JSON properties defined as string               |
| xapi.model.validateObjectType            | Fail on invalid JSON objectType property                                   |
| xapi.model.validateLocale                | Fail on invalid Locale strings                                             |
| xapi.model.validateTimestamp             | Fail on negative zero timezone offsets                                     |
| xapi.model.validateActivityDefinition    | Fail on invalid xAPI ActivityDefinition (missing properties)               |
| xapi.model.validateActor                 | Fail on invalid xAPI Actor (missing or multiple identifiers)               |
| xapi.model.validateAuthority             | Fail on invalid xAPI Authority object                                      |
| xapi.model.validateUriScheme             | Fail on invalid xAPI URI property (missing scheme)                         |
| xapi.model.validateMbox                  | Fail on invalid xAPI mbox property (invalid email or missing prefix)       |
| xapi.model.validateLocaleNotUndetermined | Fail on invalid xAPI locale property (locale is undetermined)              |
| xapi.model.validateScaledScore           | Fail on invalid xAPI scaledScore property (out of -1 - 1 range)            |
| xapi.model.validateScore                 | Fail on invalid xAPI Score (raw score is out of min/max range)             |
| xapi.model.validateStatementPlatform     | Fail on invalid xAPI context.platform (if present object must be Activity) |
| xapi.model.validateStatementRevision     | Fail on invalid xAPI context.revision (if present object must be Activity) |
| xapi.model.validateStatementListIds      | Fail on invalid xAPI statement List (conflicting statement ids)            |
| xapi.model.validateStatementVerb         | Fail on invalid xAPI voided statement (object must be StatemnetReference)  |
| xapi.model.validateUuidVariant           | Fail on invalid xAPI UUID property (must be UUID variant 4)                |

The default value is **TRUE** for all of the above properties.

## xAPI Java Model

The xAPI model can be used by clients that send xAPI data or by servers that receive xAPI data.

**The xAPI Model JAR is approximately 120 KB.** This makes it suitable for simple projects that only require basic serialisation and deserialisation.

### Getting started

To use the xAPI Model include the appropriate XML in the `dependencies` section of your `pom.xml`, as shown in the following example:

```xml
<project>
    <modelVersion>4.0.0</modelVersion>
    <artifactId>getting-started</artifactId>
    <!-- ... -->
    <dependencies>
        <!-- ... -->
        <dependency>
            <groupId>dev.learning.xapi</groupId>
            <artifactId>xapi-model</artifactId>
            <version>2.0.3</version>
        </dependency>
    </dependencies>
</project>
```

xAPI Model is available in the [Maven Central Repository](https://central.sonatype.com/artifact/dev.learning.xapi/xapi-model/).

### Creating a statement

Example:

```java
Statement statement = Statement.builder()

    .agentActor(a -> a.name("A N Other").mbox("mailto:another@example.com"))

    .verb(Verb.ATTEMPTED)

    .activityObject(o -> o.id("https://example.com/activity/simplestatement")
        .definition(d -> d.addName(Locale.ENGLISH, "Simple Statement")))

    .build();
```

### Jackson 3 compatibility

The model, client and Spring Boot starter use Spring Boot's managed Jackson 3
version. Spring Boot configures the JSON mapper and HTTP codecs normally; do not
add `spring-boot-jackson2` or select Jackson 2 HTTP converters. Existing xAPI JSON
property names and validation properties (`xapi.model.*`) are unchanged.

This is a Java API compatibility change for applications using the custom Jackson
modules, serializers, mix-ins or Spring customisers. Use `tools.jackson.databind`
and `tools.jackson.core` imports, `JsonMapper.builder()` and
`JsonMapperBuilderCustomizer`. Jackson exceptions are now unchecked. Annotation
imports from `com.fasterxml.jackson.annotation` remain unchanged, because Jackson
3 deliberately shares the `jackson-annotations` artifact. No Jackson 2 core or
databind dependency is required.

Outside Spring Boot, build an immutable mapper and register the required strict
modules before calling `build()`:

```java
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

JsonMapper objectMapper = JsonMapper.builder()
    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
    .enable(MapperFeature.ALLOW_FINAL_FIELDS_AS_MUTATORS)
    .addModule(new XapiStrictLocaleModule())
    .addModule(new XapiStrictNullValuesModule())
    .addModule(new XapiStrictObjectTypeModule())
    .addModule(new XapiStrictTimestampModule())
    .build();
```

Use `objectMapper.rebuild()` to derive another mapper, rather than mutating an
existing instance. Java time support is built in; a separate `JavaTimeModule` is
unnecessary. The Spring Boot starter enables the strict modules by default and
retains their individual validation switches, including
`xapi.model.validateJson=false` to permit trailing JSON values when required.

Signed statements still use JJWT 0.13.0 and RS512. Its `jjwt-jackson` module uses
Jackson 2, so this project instead supplies `JjwtSerializer` and `JjwtDeserializer`
through JJWT's supported serialisation interfaces. `signAndBuild` selects the
serializer automatically; applications only need the optional `jjwt-impl`
dependency to sign. When verifying signed claims, configure the parser explicitly:

```java
var claims = Jwts.parser()
    .json(new JjwtDeserializer())
    .verifyWith(publicKey)
    .build()
    .parseSignedClaims(token)
    .getPayload();
```

The adapters are in `dev.learning.xapi.jackson` and also accept an application's
configured mapper. Existing signed payloads remain verifiable without rewriting
or reserialising their bytes. Signature attachment content, length and SHA-256
metadata retain their existing representations.

Migration references:
[Jackson 3 migration guide](https://github.com/FasterXML/jackson/blob/main/jackson3/MIGRATING_TO_JACKSON_3.md),
[Spring Boot migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide#upgrading-jackson),
[JJWT custom JSON processors](https://github.com/jwtk/jjwt#custom-json-processor).

### Deserializing Statements

The Jackson ObjectMapper can be used to deserialize statements into Java objects.

Example:

```java
String json = """
    {
        "actor":{
            "objectType":"Agent",
            "name":"A N Other",
            "mbox":"mailto:another@example.com"
        },
        "verb":{
            "id":"http://adlnet.gov/expapi/verbs/attempted",
            "display":{
                "und":"attempted"
            }
        },
        "object":{
            "objectType":"Activity",
            "id":"https://example.com/activity/simplestatement",
            "definition":{
                "name":{
                "en":"Simple Statement"
                }
            }
        }
    }""";

Statement statement = objectMapper.readValue(json, Statement.class);
```

### Serializing Statements

The Jackson ObjectMapper can be used to serialize Statement objects into JSON.

Example:

```java

Statement statement = Statement.builder()
    .agentActor(a -> a.name("A N Other").mbox("mailto:another@example.com")).verb(Verb.ATTEMPTED)
    .activityObject(o -> o.id("https://example.com/activity/simplestatement")
        .definition(d -> d.addName(Locale.ENGLISH, "Simple Statement")))
    .build();

String json = objectMapper.writeValueAsString(statement);

```

### Creating a new statement using an existing statement as template

Example:

```java

Statement passed = Statement.builder()
    .agentActor(a -> a.name("A N Other").mbox("mailto:another@example.com")).verb(Verb.PASSED)
    .activityObject(o -> o.id("https://example.com/activity/simplestatement")
        .definition(d -> d.addName(Locale.ENGLISH, "Simple Statement")))
    .build();

Statement completed = passed.toBuilder().verb(Verb.COMPLETED).build();

```

### Validating Statements

Statements can be validated programmatically.

Example:

```java
Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

Statement statement = Statement.builder()

    .agentActor(a -> a.name("A N Other").mbox("mailto:another@example.com"))

    .activityObject(o -> o.id("https://example.com/xapi/activity/simplestatement"))

    .build();

Set<ConstraintViolation<Statement>> constraintViolations = validator.validate(statement);

System.out.println(constraintViolations)

// Prints [ConstraintViolationImpl{interpolatedMessage='must not be null', propertyPath=verb, rootBeanClass=class dev.learning.xapi.model.Statement, messageTemplate='{jakarta.validation.constraints.NotNull.message}'}]

```

Statements can also be validated when they are received by a method in a REST controller. The following example requires Spring MVC and the Hibernate Validator.

```java
@PostMapping
public ResponseEntity<Collection<UUID>> postStatements(
    @RequestBody List<@Valid Statement> statements) {

  // Process the statements

  return new ResponseEntity<>(HttpStatus.OK);
}

```

## Contributing

We welcome contributions! Please see [CONTRIBUTING.md](CONTRIBUTING.md) for:
- Development environment setup
- Code style guidelines
- Building and testing procedures
- Pull request process

For information about creating releases, see [RELEASING.md](RELEASING.md) (maintainers only).
