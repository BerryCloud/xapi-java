/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Actor;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.validation.constraints.HasScheme;
import dev.learning.xapi.model.validation.constraints.Statements;
import dev.learning.xapi.model.validation.constraints.ValidActor;
import dev.learning.xapi.model.validation.constraints.Variant;
import dev.learning.xapi.samples.xapiserver.security.StatementAuthority;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * Basic implementation of xAPI statements GET, PUT and POST resources.
 *
 * @see <a href=
 *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#20-resources">xAPI
 *     resources</a>
 * @author István Rátkai (Selindek)
 * @author Thomas Turrell-Croft
 */
@Validated
@RestController
@RequestMapping(value = "/xapi/statements")
public class StatementController {

  Logger log = LoggerFactory.getLogger(StatementController.class);

  private final StatementService statementService;
  private final StatementAttachments statementAttachments;
  private final StatementAuthority statementAuthority;
  private final StatementFormats formats;

  /**
   * Constructor for StatementController.
   *
   * @param statementService the statement service
   * @param statementAttachments the attachment response builder
   * @param statementAuthority maps the authenticated client to an Agent
   * @param formats the statement response projections
   */
  public StatementController(
      StatementService statementService,
      StatementAttachments statementAttachments,
      StatementAuthority statementAuthority,
      StatementFormats formats) {

    this.statementService = statementService;
    this.statementAttachments = statementAttachments;
    this.statementAuthority = statementAuthority;
    this.formats = formats;
  }

  /**
   * Gets a single voided statement.
   *
   * @param voidedStatementId the id of the voided statement
   * @param attachments whether to include binary attachments
   * @param format the statement response format
   * @param language the language preferences for canonical responses
   * @return the statement, or 404 if missing or not voided
   */
  @GetMapping(params = {"voidedStatementId", "!statementId"})
  public ResponseEntity<?> getVoidedStatement(
      @RequestParam UUID voidedStatementId,
      @RequestParam(defaultValue = "false") boolean attachments,
      @RequestParam(defaultValue = "exact") String format,
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String language) {
    return statementService
        .getVoidedStatement(voidedStatementId)
        .map(statement -> response(statement, attachments, format, language))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  /**
   * Get a single Statement.
   *
   * @param statementId the id of the statement to get.
   * @param attachments whether to include binary attachments
   * @param format the statement response format
   * @param language the language preferences for canonical responses
   * @return the ResponseEntity
   * @see <a href=
   *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#213-get-statements">GET
   *     Statements</a>
   */
  @GetMapping(params = "statementId")
  public ResponseEntity<?> getStatement(
      @RequestParam(required = true) UUID statementId,
      @RequestParam(defaultValue = "false") boolean attachments,
      @RequestParam(defaultValue = "exact") String format,
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String language) {

    log.debug("GET statement");

    final var statement = statementService.getStatement(statementId);

    return statement
        .map(value -> response(value, attachments, format, language))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  /**
   * Get a page of statements matching all supplied filters.
   *
   * @param agent the agent or identified group to match
   * @param relatedAgents whether to match agents in additional fields
   * @param verb the verb IRI
   * @param activity the activity IRI
   * @param relatedActivities whether to match activities in additional fields
   * @param registration the context registration UUID
   * @param since the exclusive lower bound on stored time
   * @param until the inclusive upper bound on stored time
   * @param limit the requested page size, or zero for the server maximum
   * @param ascending whether to return the oldest statements first
   * @param cursor the continuation position from a previous page
   * @param attachments whether to include binary attachments
   * @param format the statement response format
   * @param language the language preferences for canonical responses
   * @param request the request whose parameters are carried forward
   * @return the result page
   * @see <a href=
   *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#213-get-statements">GET
   *     Statements</a>
   */
  @GetMapping(params = {"!statementId", "!voidedStatementId"})
  public ResponseEntity<?> getStatements(
      @Valid @ValidActor @RequestParam(required = false) Actor agent,
      @RequestParam(name = "related_agents", defaultValue = "false") boolean relatedAgents,
      @HasScheme @RequestParam(required = false) URI verb,
      @HasScheme @RequestParam(required = false) URI activity,
      @RequestParam(name = "related_activities", defaultValue = "false") boolean relatedActivities,
      @Variant @RequestParam(required = false) UUID registration,
      @RequestParam(required = false) Instant since,
      @RequestParam(required = false) Instant until,
      @Pattern(regexp = "[0-9]+") @RequestParam(defaultValue = "0") String limit,
      @RequestParam(defaultValue = "false") boolean ascending,
      @RequestParam(required = false) StatementQuery.Cursor cursor,
      @RequestParam(defaultValue = "false") boolean attachments,
      @RequestParam(defaultValue = "exact") String format,
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String language,
      HttpServletRequest request) {

    log.debug("GET statements");

    final var query =
        new StatementQuery(
            agent,
            relatedAgents,
            verb,
            activity,
            relatedActivities,
            registration,
            since,
            until,
            new BigInteger(limit),
            ascending,
            cursor);
    return response(
        statementService.getStatements(query, next -> moreLink(request, next)),
        attachments,
        format,
        language);
  }

  private ResponseEntity<?> response(
      Object value, boolean attachments, String format, String language) {
    final var formatted = formats.format(value, format, language);
    return attachments
        ? ResponseEntity.ok()
            .contentType(org.springframework.http.MediaType.MULTIPART_MIXED)
            .body(statementAttachments.response(formatted))
        : ResponseEntity.ok(formatted);
  }

  private URI moreLink(HttpServletRequest request, StatementQuery.Cursor cursor) {
    final var uri = UriComponentsBuilder.fromPath(request.getRequestURI());
    request
        .getParameterMap()
        .forEach(
            (name, values) -> {
              if (!name.equals("cursor")) {
                for (var value : values) {
                  uri.queryParam(name, UriUtils.encode(value, StandardCharsets.UTF_8));
                }
              }
            });
    uri.queryParam("cursor", UriUtils.encode(cursor.toString(), StandardCharsets.UTF_8));
    return uri.build(true).toUri();
  }

  /**
   * Put Statement.
   *
   * @param statementId the statementId of the statement
   * @param statement The statement to process
   * @param principal the authenticated client
   * @return the ResponseEntity
   * @see <a href=
   *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#211-put-statements">PUT
   *     statements</a>
   */
  @PutMapping(
      params = {"statementId"},
      consumes = {"application/json", "multipart/mixed"})
  public ResponseEntity<Void> putStatement(
      @RequestParam(required = true) UUID statementId,
      @Valid @RequestBody Statement statement,
      Principal principal) {

    log.debug("PUT statement");

    statementService.processStatement(statementId, statement, statementAuthority.from(principal));

    return new ResponseEntity<>(HttpStatus.NO_CONTENT);
  }

  /**
   * Post Statements.
   *
   * @param statements The statements to process.
   * @param principal the authenticated client
   * @return the ResponseEntity
   * @see <a href=
   *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#212-post-statements">POST
   *     statements</a>
   */
  @PostMapping(consumes = {"application/json", "multipart/mixed"})
  public ResponseEntity<Collection<UUID>> postStatements(
      @RequestBody @Statements List<@Valid Statement> statements, Principal principal) {

    log.debug("POST statements");

    return new ResponseEntity<>(
        statementService.processStatements(statements, statementAuthority.from(principal)),
        HttpStatus.OK);
  }
}
