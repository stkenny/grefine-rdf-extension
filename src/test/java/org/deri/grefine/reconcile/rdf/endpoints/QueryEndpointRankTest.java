package org.deri.grefine.reconcile.rdf.endpoints;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.deri.grefine.reconcile.model.ReconciliationCandidate;
import org.testng.annotations.Test;

public class QueryEndpointRankTest {

    private static final String CONCEPT = "http://www.w3.org/2004/02/skos/core#Concept";

    private ReconciliationCandidate candidate(String id, String... types) {
        return new ReconciliationCandidate(id, id, types, 1.0, false);
    }

    @Test
    public void entityBeatsCategoryOfTheSameName() {
        List<ReconciliationCandidate> ranked = QueryEndpointImpl.rank(Arrays.asList(
                candidate("category", CONCEPT), candidate("country", "http://dbpedia.org/ontology/Country")), 3, 0.9);
        assertEquals(ranked.get(0).getId(), "country");
        assertTrue(ranked.get(0).isMatch());
        assertFalse(ranked.get(1).isMatch());
    }

    @Test
    public void loneConceptStillMatches() {
        List<ReconciliationCandidate> ranked = QueryEndpointImpl.rank(
                Arrays.asList(candidate("concept", CONCEPT)), 3, 0.9);
        assertTrue(ranked.get(0).isMatch());
    }
}
