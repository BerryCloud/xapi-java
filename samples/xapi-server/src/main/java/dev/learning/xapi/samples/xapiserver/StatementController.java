/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import dev.learning.xapi.model.Actor;
import dev.learning.xapi.model.Statement;
import dev.learning.xapi.model.StatementResult;
import dev.learning.xapi.model.validation.constraints.HasScheme;
import dev.learning.xapi.model.validation.constraints.Statements;
import dev.learning.xapi.model.validation.constraints.ValidActor;
import dev.learning.xapi.model.validation.constraints.Variant;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.math.BigInteger;
import java.net.URI;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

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

  /**
   * Constructor for StatementController.
   *
   * @param statementService the statement service
   */
  public StatementController(StatementService statementService) {

    this.statementService = statementService;
  }

  /**
   * Handles voided statement retrieval until voiding support is implemented.
   *
   * @param voidedStatementId the id of the voided statement
   * @return a not implemented response
   */
  @GetMapping(params = {"voidedStatementId", "!statementId"})
  public ResponseEntity<Void> getVoidedStatement(@RequestParam UUID voidedStatementId) {
    return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).build();
  }

  /**
   * Get a single Statement.
   *
   * @param statementId the id of the statement to get.
   * @return the ResponseEntity
   * @see <a href=
   *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#213-get-statements">GET
   *     Statements</a>
   */
  @GetMapping(params = "statementId")
  public ResponseEntity<Statement> getStatement(@RequestParam(required = true) UUID statementId) {

    log.debug("GET statement");

    final var statement = statementService.getStatement(statementId);

    return statement.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
  }

  /**
   * Get a page of statements matching all supplied filters.
   *
   * @param agent the agent or identified group to match
   * @param verb the verb IRI
   * @param activity the object activity IRI
   * @param registration the context registration UUID
   * @param since the exclusive lower bound on stored time
   * @param until the inclusive upper bound on stored time
   * @param limit the requested page size, or zero for the server maximum
   * @param ascending whether to return the oldest statements first
   * @param request the request whose resource path is used for the continuation link
   * @return the result page
   * @see <a href=
   *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#213-get-statements">GET
   *     Statements</a>
   */
  @GetMapping(params = {"!statementId", "!voidedStatementId", "!cursor"})
  public ResponseEntity<StatementResult> getStatements(
      @Valid @ValidActor @RequestParam(required = false) Actor agent,
      @HasScheme @RequestParam(required = false) URI verb,
      @HasScheme @RequestParam(required = false) URI activity,
      @Variant @RequestParam(required = false) UUID registration,
      @RequestParam(required = false) Instant since,
      @RequestParam(required = false) Instant until,
      @Pattern(regexp = "[0-9]+") @RequestParam(defaultValue = "0") String limit,
      @RequestParam(defaultValue = "false") boolean ascending,
      HttpServletRequest request) {

    log.debug("GET statements");

    final var query =
        new StatementQuery(
            agent == null ? null : StatementAgentIdentity.key(agent),
            verb,
            activity,
            registration,
            since,
            until,
            new BigInteger(limit),
            ascending,
            null);
    return ResponseEntity.ok(
        statementService.getStatements(query, next -> moreLink(request, next)));
  }

  /**
   * Gets the next page using a previously issued continuation token.
   *
   * @param cursor the token returned in the more link
   * @param request the request whose resource path is used for the next link
   * @return the result page or 404 if the token is unknown or expired
   */
  @GetMapping(params = {"cursor", "!statementId", "!voidedStatementId"})
  public ResponseEntity<StatementResult> getMoreStatements(
      @RequestParam UUID cursor, HttpServletRequest request) {
    return statementService
        .getMoreStatements(cursor, next -> moreLink(request, next))
        .map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  private URI moreLink(HttpServletRequest request, UUID cursor) {
    return UriComponentsBuilder.fromPath(request.getRequestURI())
        .queryParam("cursor", cursor)
        .build(true)
        .toUri();
  }

  /**
   * Put Statement.
   *
   * @param statementId the statementId of the statement
   * @param statement The statement to process
   * @return the ResponseEntity
   * @see <a href=
   *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#211-put-statements">PUT
   *     statements</a>
   */
  @PutMapping(
      params = {"statementId"},
      consumes = {"application/json"})
  public ResponseEntity<Void> putStatement(
      @RequestParam(required = true) UUID statementId, @Valid @RequestBody Statement statement) {

    log.debug("PUT statement");

    statementService.processStatement(statementId, statement);

    return new ResponseEntity<>(HttpStatus.NO_CONTENT);
  }

  /**
   * Post Statements.
   *
   * @param statements The statements to process.
   * @return the ResponseEntity
   * @see <a href=
   *     "https://github.com/adlnet/xAPI-Spec/blob/master/xAPI-Communication.md#212-post-statements">POST
   *     statements</a>
   */
  @PostMapping(consumes = {"application/json"})
  public ResponseEntity<Collection<UUID>> postStatements(
      @RequestBody @Statements List<@Valid Statement> statements) {

    log.debug("POST statements");

    return new ResponseEntity<>(statementService.processStatements(statements), HttpStatus.OK);
  }
}
