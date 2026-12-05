/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.samples.xapiserver;

import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

class StatementPageRepositoryImpl implements StatementPageRepository {

  private static final String MATCH_SET =
      """
      %s as (
        select candidate.id as id from StatementEntity candidate where %s
        union all
        select candidate.id as id from %s reached
        join StatementEntity candidate on candidate.referenceId = reached.id
        where case when %s then false else true end = true
      )
      """;

  private final EntityManager entityManager;

  StatementPageRepositoryImpl(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  public List<StatementEntity> findMatchingPage(StatementQuery query, int maxRows) {
    final Map<String, Object> parameters = new HashMap<>();
    final var matchSets = matchSets(query, parameters);
    final var hql = new StringBuilder();
    if (matchSets.isEmpty()) {
      hql.append("select s from StatementEntity s");
    } else {
      hql.append("with ");
      hql.append(String.join(", ", matchSets.stream().map(MatchSet::cte).toList()));
      // Join the uncorrelated intersection once before looking up and paging the statements.
      hql.append(" select s from (");
      hql.append(String.join(" intersect ", matchSets.stream().map(MatchSet::selectIds).toList()));
      hql.append(") matches join StatementEntity s on s.id = matches.id");
    }

    hql.append(
        """
         where (s.voiding = true or not exists (
          select 1 from StatementEntity v where v.voiding = true and v.referenceId = s.id
        ))
        """);
    if (query.since() != null) {
      hql.append(" and s.stored > :since");
      parameters.put("since", query.since());
    }
    if (query.until() != null) {
      hql.append(" and s.stored <= :until");
      parameters.put("until", query.until());
    }
    if (query.cursor() != null) {
      hql.append(query.ascending() ? " and (s.stored, s.id) > " : " and (s.stored, s.id) < ");
      hql.append("(:cursorStored, :cursorId)");
      parameters.put("cursorStored", query.cursor().stored());
      parameters.put("cursorId", query.cursor().id());
    }
    final var direction = query.ascending() ? " asc" : " desc";
    hql.append(" order by s.stored").append(direction).append(", s.id").append(direction);

    final var page = entityManager.createQuery(hql.toString(), StatementEntity.class);
    parameters.forEach(page::setParameter);
    return page.setMaxResults(maxRows).getResultList();
  }

  private static List<MatchSet> matchSets(StatementQuery query, Map<String, Object> parameters) {
    final List<MatchSet> filters = new ArrayList<>();
    if (query.verb() != null) {
      filters.add(new MatchSet("verbMatches", "candidate.verb = :verb"));
      parameters.put("verb", query.verb().toString());
    }
    if (query.activity() != null) {
      var predicate = "candidate.activity = :activity";
      parameters.put("activity", query.activity().toString());
      if (query.relatedActivities()) {
        predicate += " or :relatedActivity member of candidate.relatedIdentities";
        parameters.put("relatedActivity", StatementRelatedIdentities.activityKey(query.activity()));
      }
      filters.add(new MatchSet("activityMatches", predicate));
    }
    if (query.registration() != null) {
      filters.add(new MatchSet("registrationMatches", "candidate.registration = :registration"));
      parameters.put("registration", query.registration());
    }
    final var agent = query.agent() == null ? null : StatementAgentIdentity.key(query.agent());
    if (agent != null) {
      var predicate = ":agent member of candidate.agentIdentities";
      if (query.relatedAgents()) {
        predicate += " or :agent member of candidate.relatedIdentities";
      }
      filters.add(new MatchSet("agentMatches", predicate));
      parameters.put("agent", agent);
    }
    return filters;
  }

  private record MatchSet(String name, String predicate) {

    String cte() {
      // Each statement has at most one outgoing object reference. A reached cycle must
      // contain a seed, so skipping seeds in the recursive step both stops cycles and
      // prevents visiting a statement from more than one seed.
      return MATCH_SET.formatted(name, predicate, name, predicate);
    }

    String selectIds() {
      return "select distinct reached.id as id from " + name + " reached";
    }
  }
}
