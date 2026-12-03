/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.learning.xapi.autoconfigure.model.XapiModelAutoConfiguration;
import dev.learning.xapi.samples.xapiserver.security.LrsSecurityConfiguration;
import dev.learning.xapi.samples.xapiserver.security.StatementAuthority;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Statement Controller Test.
 *
 * @author Martin Myslik
 * @author Thomas Turrell-Croft
 * @author István Rátkai (Selindek)
 */
@Import({
  StatementConsistency.class,
  WebMvcConfiguration.class,
  LrsSecurityConfiguration.class,
  StatementAuthority.class,
  TestBasicAuthentication.class
})
@ImportAutoConfiguration(XapiModelAutoConfiguration.class)
@WebMvcTest(StatementController.class)
class StatementControllerTest {

  private static final String VALID_STATEMENT =
      """
      {
        "actor": {"mbox": "mailto:another@example.com"},
        "verb": {"id": "https://example.com/verb"},
        "object": {"id": "https://example.com/activity"}
      }
      """;

  private static final String FULL_STATEMENT =
      """
      {"actor":{"objectType":"Agent","name":"A N Other","mbox":"mailto:another@example.com"},
       "verb":{"id":"http://adlnet.gov/expapi/verbs/attempted","display":{"und":"attempted"}},
       "object":{"objectType":"Activity","id":"https://example.com/activity/simplestatement",
                 "definition":{"name":{"en":"Simple Statement"}}}}
      """;

  @Autowired private MockMvc mvc;

  @MockitoBean private StatementService statementService;
  @MockitoBean private StatementAttachments statementAttachments;
  @MockitoBean private StatementFormats formats;

  @ParameterizedTest
  @ValueSource(strings = {"text/plain", "multipart/form-data; boundary=example"})
  void whenPostingUnsupportedStatementMediaTypeThenStatusIsBadRequest(String contentType)
      throws Exception {
    // When Posting An Unsupported Statement Media Type
    mvc.perform(
            post("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .contentType(contentType)
                .content(VALID_STATEMENT))

        // Then Status Is Bad Request
        .andExpect(status().isBadRequest());
    verifyNoInteractions(statementService);
  }

  @Test
  void whenPuttingStatementThenStatusIsNoContentWithXapiHeaders() throws Exception {

    // When Putting Statement
    mvc.perform(
            put("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .content(FULL_STATEMENT)
                .contentType(MediaType.APPLICATION_JSON_VALUE)
                .param("statementId", "04417d92-2d51-4789-92b0-62b0a1b0127b"))

        // Then Status Is No Content With Xapi Headers
        .andExpect(status().isNoContent())
        .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
        .andExpect(header().string("X-Experience-API-Consistent-Through", notNullValue()));
  }

  @ParameterizedTest
  @MethodSource("postedStatements")
  void whenPostingStatementsThenStatusIsOkWithXapiHeaders(String body) throws Exception {

    // When Posting Statements
    mvc.perform(
            post("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .content(body)
                .contentType(MediaType.APPLICATION_JSON))

        // Then Status Is Ok With Xapi Headers
        .andExpect(status().isOk())
        .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
        .andExpect(header().string("X-Experience-API-Consistent-Through", notNullValue()));
  }

  @Test
  void whenGettingStatementsWithPositiveZeroOffsetThenPassesParsedSinceToService()
      throws Exception {

    // When Getting Statements With Positive Zero Offset
    mvc.perform(
            get("/xapi/statements?since=2017-03-01T12:30:00.000+00")
                .header("X-Experience-API-Version", "1.0.3"))

        // Then Passes Parsed Since To Service
        .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
        .andExpect(header().string("X-Experience-API-Consistent-Through", notNullValue()))
        .andExpect(status().isOk());
    verify(statementService)
        .getStatements(
            argThat(query -> Instant.parse("2017-03-01T12:30:00Z").equals(query.since())), any());
  }

  @Test
  void whenGettingStatementsWithNegativeZeroOffsetThenStatusIsBadRequestWithXapiHeaders()
      throws Exception {

    // When Getting Statements With Negative Zero Offset
    mvc.perform(
            get("/xapi/statements?since=2017-03-01T12:30:00.000-00")
                .header("X-Experience-API-Version", "1.0.3"))

        // Then Status Is Bad Request With Xapi Headers
        .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
        .andExpect(header().string("X-Experience-API-Consistent-Through", notNullValue()))
        .andExpect(status().isBadRequest());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "unknown", "StatementId", "VoidedStatementId", "Agent", "Verb", "Activity",
        "Registration", "Related_activities", "Related_agents", "Since", "Until", "Limit",
        "Format", "Attachments", "Ascending", "Cursor"
      })
  void whenGettingStatementsWithUnknownOrMiscapitalisedParameterThenRejectsWithoutCallingService(
      String parameter) throws Exception {

    // When Getting Statements With Unknown Or Miscapitalised Parameter
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param(parameter, "value"))

        // Then Rejects Without Calling Service
        .andExpect(status().isBadRequest())
        .andExpect(header().string("X-Experience-API-Version", "1.0.3"))
        .andExpect(header().string("X-Experience-API-Consistent-Through", notNullValue()));
    verifyNoInteractions(statementService);
  }

  @ParameterizedTest
  @MethodSource("incompatibleParameters")
  void whenGettingSingleStatementWithFilterThenRejectsWithoutCallingService(
      String id, String filter) throws Exception {

    // When Getting Single Statement With Filter
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param(id, "04417d92-2d51-4789-92b0-62b0a1b0127b")
                .param(filter, "value"))

        // Then Rejects Without Calling Service
        .andExpect(status().isBadRequest());
    verifyNoInteractions(statementService);
  }

  @Test
  void whenGettingStatementWithBothIdsThenRejectsWithoutCallingService() throws Exception {

    // When Getting Statement With Both Ids
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", "04417d92-2d51-4789-92b0-62b0a1b0127b")
                .param("voidedStatementId", "676d2f88-7cf2-4aac-857f-c307a6a74c5b"))

        // Then Rejects Without Calling Service
        .andExpect(status().isBadRequest());
    verifyNoInteractions(statementService);
  }

  @ParameterizedTest
  @CsvSource({"format,exact", "attachments,false"})
  void
      whenGettingMissingStatementWithRepresentationParameterThenCallsSingleLookupAndReturnsNotFound(
          String parameter, String value) throws Exception {
    final var id = UUID.fromString("04417d92-2d51-4789-92b0-62b0a1b0127b");
    when(statementService.getStatement(id)).thenReturn(Optional.empty());

    // When Getting Missing Statement With Representation Parameter
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", id.toString())
                .param(parameter, value))

        // Then Calls Single Lookup And Returns Not Found
        .andExpect(status().isNotFound());
    verify(statementService).getStatement(id);
  }

  @Test
  void whenGettingMissingVoidedStatementThenCallsVoidedLookupAndReturnsNotFound() throws Exception {

    // When Getting Missing Voided Statement
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("voidedStatementId", "04417d92-2d51-4789-92b0-62b0a1b0127b")
                .param("format", "exact")
                .param("attachments", "false"))

        // Then Calls Voided Lookup And Returns Not Found
        .andExpect(status().isNotFound());
    verify(statementService)
        .getVoidedStatement(UUID.fromString("04417d92-2d51-4789-92b0-62b0a1b0127b"));
  }

  @Test
  void whenGettingStatementsWithRecognisedParametersThenCallsListLookup() throws Exception {

    // When Getting Statements With Recognised Parameters
    mvc.perform(
            get("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("agent", "{\"mbox\":\"mailto:another@example.com\"}")
                .param("verb", "https://example.com/verb")
                .param("activity", "https://example.com/activity")
                .param("registration", "04417d92-2d51-4789-92b0-62b0a1b0127b")
                .param("related_activities", "false")
                .param("related_agents", "false")
                .param("until", "2026-10-15T18:00:00Z")
                .param("limit", "10")
                .param("format", "exact")
                .param("attachments", "false")
                .param("ascending", "true"))

        // Then Calls List Lookup
        .andExpect(status().isOk());
    verify(statementService).getStatements(any(StatementQuery.class), any());
  }

  @ParameterizedTest
  @CsvSource({
    "cursor,invalid",
    "agent,{}",
    "agent,'{\"objectType\":\"Group\",\"member\":[{\"mbox\":\"mailto:member@example.com\"}]}'",
    "verb,relative/path",
    "activity,relative/path",
    "registration,invalid",
    "since,invalid",
    "until,invalid",
    "limit,-1",
    "limit,1.5",
    "limit,0x1",
    "ascending,1",
    "related_agents,yes",
    "related_activities,1",
    "format,invalid"
  })
  void whenGettingStatementsWithInvalidParameterValueThenRejectsWithoutCallingService(
      String name, String value) throws Exception {

    // When Getting Statements With Invalid Parameter Value
    mvc.perform(
            get("/xapi/statements").header("X-Experience-API-Version", "1.0.3").param(name, value))

        // Then Rejects Without Calling Service
        .andExpect(status().isBadRequest());

    verifyNoInteractions(statementService);
  }

  @Test
  void whenHeadingStatementsWithUnknownParameterThenRejectsWithoutCallingService()
      throws Exception {

    // When Heading Statements With Unknown Parameter
    mvc.perform(
            head("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("unknown", "value"))

        // Then Rejects Without Calling Service
        .andExpect(status().isBadRequest());
    verifyNoInteractions(statementService);
  }

  @Test
  void whenPuttingStatementWithUnknownParameterThenRejectsWithoutCallingService() throws Exception {

    // When Putting Statement With Unknown Parameter
    mvc.perform(
            put("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("statementId", "04417d92-2d51-4789-92b0-62b0a1b0127b")
                .param("unknown", "value")
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_STATEMENT))

        // Then Rejects Without Calling Service
        .andExpect(status().isBadRequest());
    verifyNoInteractions(statementService);
  }

  @Test
  void whenPostingStatementWithUnknownParameterThenRejectsWithoutCallingService() throws Exception {

    // When Posting Statement With Unknown Parameter
    mvc.perform(
            post("/xapi/statements")
                .header("X-Experience-API-Version", "1.0.3")
                .param("unknown", "value")
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_STATEMENT))

        // Then Rejects Without Calling Service
        .andExpect(status().isBadRequest());
    verifyNoInteractions(statementService);
  }

  // Fixtures and requests

  private static Stream<String> postedStatements() {
    return Stream.of(
        FULL_STATEMENT.replaceFirst("\\{", "{\"id\":\"676d2f88-7cf2-4aac-857f-c307a6a74c5b\","),
        "[" + FULL_STATEMENT + "," + FULL_STATEMENT + "]");
  }

  static Stream<Arguments> incompatibleParameters() {
    return Stream.of("statementId", "voidedStatementId")
        .flatMap(
            id ->
                Stream.of(
                        "agent",
                        "verb",
                        "activity",
                        "registration",
                        "related_activities",
                        "related_agents",
                        "since",
                        "until",
                        "limit",
                        "ascending",
                        "cursor")
                    .map(filter -> Arguments.of(id, filter)));
  }
}
