package org.deri.grefine.reconcile.rdf.endpoints;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import org.apache.jena.sparql.engine.http.QueryExceptionHTTP;
import java.util.Set;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.Collections;
import java.util.Collection;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.deri.grefine.reconcile.model.ReconciliationCandidate;
import org.deri.grefine.reconcile.model.ReconciliationRequest;
import org.deri.grefine.reconcile.model.SearchResultItem;
import org.deri.grefine.reconcile.rdf.executors.QueryExecutor;
import org.deri.grefine.reconcile.rdf.factories.PreviewResourceCannedQuery;
import org.deri.grefine.reconcile.rdf.factories.SparqlQueryFactory;
import org.deri.grefine.reconcile.rdf.factories.VirtuosoSparqlQueryFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonGenerationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Multimap;
import org.apache.jena.query.ResultSet;

public class QueryEndpointImpl implements QueryEndpoint {

    private static final String SKOS_CONCEPT = "http://www.w3.org/2004/02/skos/core#Concept";
    final static Logger logger = LoggerFactory.getLogger("QueryEndpointImpl");
    protected SparqlQueryFactory queryFactory;
    protected QueryExecutor queryExecutor;

    public QueryEndpointImpl(SparqlQueryFactory queryFactory, QueryExecutor queryExecutor) {
        this.queryFactory = queryFactory;
        this.queryExecutor = queryExecutor;
    }

    private static final long PAUSE_BETWEEN_QUERIES_MILLIS = 300;

    @Override
    public List<ReconciliationCandidate> reconcileEntities(ReconciliationRequest request, ImmutableList<String> searchPropertyUris, double matchThreshold) {
        Map<String, RuntimeException> failures = new HashMap<String, RuntimeException>();
        Map<String, List<ReconciliationCandidate>> results = reconcileBatch(
                Collections.singletonMap("q", request), searchPropertyUris, matchThreshold, failures);
        if (failures.containsKey("q")) {
            throw failures.get("q");
        }
        return results.get("q");
    }

    /**
     * reconciles several names, looking up the types of all their candidates together.
     * Names that fail are reported in failures and are missing from the result.
     */
    public Map<String, List<ReconciliationCandidate>> reconcileBatch(Map<String, ReconciliationRequest> requests,
            ImmutableList<String> searchPropertyUris, double matchThreshold, Map<String, RuntimeException> failures) {
        Map<String, List<ReconciliationCandidate>> results = new LinkedHashMap<String, List<ReconciliationCandidate>>();
        int sent = 0;

        //exact lookups. Checked here rather than in a subclass so that already saved services benefit too
        for (Map.Entry<String, ReconciliationRequest> entry : requests.entrySet()) {
            List<ReconciliationCandidate> candidates = new ArrayList<ReconciliationCandidate>();
            results.put(entry.getKey(), candidates);
            if (!(this.queryFactory instanceof VirtuosoSparqlQueryFactory)) {
                continue;
            }
            pause(sent++);
            String exactSparql = ((VirtuosoSparqlQueryFactory) this.queryFactory)
                    .getExactMatchReconciliationSparqlQuery(entry.getValue(), searchPropertyUris);
            try {
                candidates.addAll(findCandidates(exactSparql, entry.getValue(), searchPropertyUris, matchThreshold));
            } catch (RuntimeException e) {
                if (isRateLimit(e)) {
                    //another query now would only be rejected too
                    failures.put(entry.getKey(), e);
                } else {
                    logger.warn("exact lookup failed for query: {} {}", exactSparql, describe(e));
                }
            }
        }
        populateTypes(requests, results.values());

        //text search where there is no exact hit, or only SKOS concepts
        Map<String, List<ReconciliationCandidate>> foundByKey = new LinkedHashMap<String, List<ReconciliationCandidate>>();
        Map<String, ReconciliationRequest> searched = new LinkedHashMap<String, ReconciliationRequest>();
        for (Map.Entry<String, ReconciliationRequest> entry : requests.entrySet()) {
            List<ReconciliationCandidate> candidates = results.get(entry.getKey());
            if (failures.containsKey(entry.getKey()) || !(candidates.isEmpty() || allConceptsOnly(candidates))) {
                continue;
            }
            pause(sent++);
            try {
                String sparql = this.queryFactory.getReconciliationSparqlQuery(entry.getValue(), searchPropertyUris);
                List<ReconciliationCandidate> found = findCandidates(sparql, entry.getValue(), searchPropertyUris, matchThreshold);
                found.removeAll(candidates);
                foundByKey.put(entry.getKey(), found);
                searched.put(entry.getKey(), entry.getValue());
            } catch (RuntimeException e) {
                failures.put(entry.getKey(), e);
            }
        }
        populateTypes(searched, foundByKey.values());
        for (Map.Entry<String, List<ReconciliationCandidate>> entry : foundByKey.entrySet()) {
            results.get(entry.getKey()).addAll(entry.getValue());
        }

        for (Map.Entry<String, ReconciliationRequest> entry : requests.entrySet()) {
            String key = entry.getKey();
            if (failures.containsKey(key)) {
                results.remove(key);
                continue;
            }
            ReconciliationRequest request = entry.getValue();
            results.put(key, rank(results.get(key), request.getLimit(), matchThreshold));
            logger.info("query '{}' types {} -> {} candidates", request.getQueryString(),
                    Arrays.toString(request.getTypes()), results.get(key).size());
        }
        return results;
    }

    //for the names with no type specified, populate types with a single query
    private void populateTypes(Map<String, ReconciliationRequest> requests, Collection<List<ReconciliationCandidate>> lists) {
        Set<String> entities = new LinkedHashSet<String>();
        List<ReconciliationCandidate> untyped = new ArrayList<ReconciliationCandidate>();
        //requests of one batch normally share their type setting
        boolean wanted = requests.values().stream().anyMatch(r -> r.getTypes().length == 0);
        if (!wanted) {
            return;
        }
        for (List<ReconciliationCandidate> candidates : lists) {
            for (ReconciliationCandidate candidate : candidates) {
                untyped.add(candidate);
                entities.add(candidate.getId());
            }
        }
        if (entities.isEmpty()) {
            return;
        }
        try {
            String typeSparql = this.queryFactory.getTypesOfEntitiesQuery(ImmutableList.copyOf(entities));
            ResultSet typeResultSet = this.queryExecutor.sparql(typeSparql);
            Multimap<String, String> typesMap = this.queryFactory.wrapTypesOfEntities(typeResultSet);
            for (ReconciliationCandidate candidate : untyped) {
                candidate.setTypes(typesMap.get(candidate.getId()).toArray(new String[]{}));
            }
        } catch (RuntimeException e) {
            //better to return candidates without types than to lose the whole batch
            logger.warn("type lookup failed {}", describe(e));
        }
    }

    private static void pause(int queriesSent) {
        if (queriesSent == 0) {
            return;
        }
        try {
            Thread.sleep(PAUSE_BETWEEN_QUERIES_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isRateLimit(RuntimeException e) {
        return e instanceof QueryExceptionHTTP && ((QueryExceptionHTTP) e).getStatusCode() == 429;
    }

    private static String describe(RuntimeException e) {
        return e instanceof QueryExceptionHTTP
                ? e.getMessage() + ", endpoint said: " + ((QueryExceptionHTTP) e).getResponse()
                : e.toString();
    }

    private static boolean isConceptOnly(ReconciliationCandidate candidate) {
        String[] types = candidate.getTypes();
        return types.length == 1 && SKOS_CONCEPT.equals(types[0]);
    }

    private static boolean allConceptsOnly(List<ReconciliationCandidate> candidates) {
        return candidates.stream().allMatch(QueryEndpointImpl::isConceptOnly);
    }

    /**
     * orders by score, with bare SKOS concepts last when something else also passes the threshold,
     * and auto-matches only a single winner
     */
    static List<ReconciliationCandidate> rank(List<ReconciliationCandidate> candidates, int limit, double matchThreshold) {
        boolean preferOthers = candidates.stream()
                .anyMatch(c -> !isConceptOnly(c) && c.getScore() >= matchThreshold);
        Comparator<ReconciliationCandidate> conceptsLast =
                Comparator.comparing(c -> preferOthers && isConceptOnly(c));
        List<ReconciliationCandidate> ranked = new ArrayList<ReconciliationCandidate>(candidates);
        ranked.sort(conceptsLast.thenComparing(Comparator.comparingDouble(ReconciliationCandidate::getScore).reversed()));

        List<ReconciliationCandidate> winners = new ArrayList<ReconciliationCandidate>();
        for (ReconciliationCandidate candidate : ranked) {
            candidate.setMatch(false);
            if (candidate.getScore() >= matchThreshold && !(preferOthers && isConceptOnly(candidate))) {
                winners.add(candidate);
            }
        }
        if (winners.size() == 1) {
            winners.get(0).setMatch(true);
        }
        int max = limit > 0 ? limit : ranked.size();
        return new ArrayList<ReconciliationCandidate>(ranked.subList(0, Math.min(max, ranked.size())));
    }

    private List<ReconciliationCandidate> findCandidates(String sparql, ReconciliationRequest request,
            ImmutableList<String> searchPropertyUris, double matchThreshold) {
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return this.queryFactory.wrapReconciliationResultset(resultSet, request.getQueryString(),
                searchPropertyUris, request.getLimit(), matchThreshold);
    }

    @Override
    public void save(String serviceId, FileOutputStream out) throws IOException {
        queryExecutor.save(serviceId, out);
    }

    @Override
    public void write(JsonGenerator writer) throws JsonGenerationException, IOException {
        writer.writeStartObject();
        writer.writeStringField("type", getType());
        writer.writeFieldName("queryFactory");
        this.queryFactory.write(writer);
        writer.writeFieldName("queryExecutor");
        this.queryExecutor.write(writer);
        writer.writeEndObject();
    }

    @Override
    public ImmutableList<SearchResultItem> suggestType(String prefix, int limit) {
        String sparql = this.queryFactory.getTypeSuggestSparqlQuery(prefix, limit);
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return queryFactory.wrapTypeSuggestResultSet(resultSet, prefix, limit);
    }

    @Override
    public ImmutableList<SearchResultItem> suggestProperty(String prefix, String typeUri, int limit) {
        String sparql = this.queryFactory.getPropertySuggestSparqlQuery(prefix, typeUri, limit);
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return queryFactory.wrapPropertySuggestResultSet(resultSet, prefix, limit);
    }

    @Override
    public ImmutableList<SearchResultItem> suggestProperty(String prefix, int limit) {
        String sparql = this.queryFactory.getPropertySuggestSparqlQuery(prefix, limit);
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return queryFactory.wrapPropertySuggestResultSet(resultSet, prefix, limit);
    }


    @Override
    public ImmutableList<SearchResultItem> getSampleInstances(String typeUri, ImmutableList<String> searchPropertyUris, int limit) {
        String sparql = this.queryFactory.getSampleInstancesSparqlQuery(typeUri, searchPropertyUris, limit);
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return this.queryFactory.wrapSampleInstancesResultSet(resultSet, typeUri, searchPropertyUris, limit);
    }

    @Override
    public ImmutableList<String[]> getSampleValuesOfProperty(String propertyUri, int limit) {
        String sparql = this.queryFactory.getSampleValuesOfPropertySparqlQuery(propertyUri, limit);
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return this.queryFactory.wrapSampleValuesOfPropertyResultSet(resultSet, propertyUri, limit);
    }

    @Override
    public Multimap<String, String> getResourcePropertiesMap(String resourceUri, int limit) {
        String sparql = this.queryFactory.getResourcePropertiesMapSparqlQuery(resourceUri, limit);
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return this.queryFactory.wrapResourcePropertiesMapResultSet(resultSet, resourceUri, limit);
    }


    @Override
    public Multimap<String, String> getResourcePropertiesMap(PreviewResourceCannedQuery cannedQuery, String resourceUri) {
        String sparql = this.queryFactory.getResourcePropertiesMapSparqlQuery(cannedQuery, resourceUri);
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return this.queryFactory.wrapResourcePropertiesMapResultSet(cannedQuery, resultSet);
    }

    @Override
    public ImmutableList<SearchResultItem> searchForEntities(String prefix, ImmutableList<String> searchPropertyUris, int limit) {
        String sparql = this.queryFactory.getEntitySearchSparqlQuery(prefix, searchPropertyUris, limit);
        ResultSet resultSet = this.queryExecutor.sparql(sparql);
        return this.queryFactory.wrapEntitySearchResultSet(resultSet, limit);
    }

    @Override
    public void initialize(FileInputStream in) {
        queryExecutor.initialize(in);
    }

    @Override
    public ResultSet select(String sparql) {
        return queryExecutor.sparql(sparql);
    }

    //String key to identify the type of the Query Endpoint
    protected String getType() {
        return "default";
    }
}