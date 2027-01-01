package org.deri.grefine.reconcile.rdf;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;
import org.deri.grefine.reconcile.model.AbstractReconciliationService;
import org.deri.grefine.reconcile.model.ReconciliationCandidate;
import org.deri.grefine.reconcile.model.ReconciliationRequest;
import org.deri.grefine.reconcile.model.ReconciliationResponse;
import org.deri.grefine.reconcile.model.SearchResultItem;
import org.deri.grefine.reconcile.rdf.endpoints.QueryEndpoint;
import org.deri.grefine.reconcile.rdf.endpoints.QueryEndpointImpl;
import org.deri.grefine.reconcile.rdf.factories.PreviewResourceCannedQuery;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonGenerationException;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.google.common.collect.Multimap;

/**
 * @author fadmaa
 * also implements reconcile so that it differentiate between reconcile request without type ==> gussType Request and those with types ==> reconcile
 */
public class RdfReconciliationService extends AbstractReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(RdfReconciliationService.class);
    protected ImmutableList<String> searchPropertyUris;
    protected QueryEndpoint queryEndpoint;

    /**
     * the limit used when guessing types... this depends on the data that are queried
     */
    protected final int limitForSuggestion;
    protected final double matchThreshold;
//	protected final String labelPropertyUri;

    protected PreviewResourceCannedQuery previewResourceCannedQuery;

    /**
     * @param searchPropertyUris list of property URIs that will be used for full text search and for retrieving items name (i.e. displayed label)
     * @param freemarkerConfig
     */
    public RdfReconciliationService(String id, String name, ImmutableList<String> searchPropertyUris, QueryEndpoint queryEndpoint,
                                    double matchThreshold) {
        super(id, name);
        this.searchPropertyUris = searchPropertyUris;
        this.queryEndpoint = queryEndpoint;
        //TODO hard-coded value
        this.limitForSuggestion = LIMIT_FOR_SUGGESTION;
        this.matchThreshold = matchThreshold;
        try {
            //TODO hard-coded for now.. accept as parameter if you need services to use different properties for perviewing
            InputStream in = this.getClass().getResourceAsStream("/files/preview_properties.properties");
            this.previewResourceCannedQuery = new PreviewResourceCannedQuery(in);
        } catch (IOException e) {
        }
    }

    public RdfReconciliationService(String id, String name, QueryEndpoint queryEndpoint, double matchThreshold) {
        this(id, name, ImmutableList.of(RDFS_LABEL), queryEndpoint, matchThreshold);
    }

    @Override
    public ReconciliationResponse reconcile(ReconciliationRequest request) {
        List<ReconciliationCandidate> candidates = queryEndpoint.reconcileEntities(request, searchPropertyUris, matchThreshold);
        return wrapCandidates(candidates);
    }

    @Override
    public ImmutableMap<String, ReconciliationResponse> reconcile(ImmutableMap<String, ReconciliationRequest> multiQueryRequest) {
        //subclasses of the endpoint override single reconciliation, so only batch for the class itself
        if (queryEndpoint.getClass() != QueryEndpointImpl.class) {
            return super.reconcile(multiQueryRequest);
        }
        Map<String, RuntimeException> failures = new HashMap<String, RuntimeException>();
        Map<String, List<ReconciliationCandidate>> results = ((QueryEndpointImpl) queryEndpoint)
                .reconcileBatch(multiQueryRequest, searchPropertyUris, matchThreshold, failures);
        ImmutableMap.Builder<String, ReconciliationResponse> responses = ImmutableMap.builder();
        for (Map.Entry<String, ReconciliationRequest> entry : multiQueryRequest.entrySet()) {
            String key = entry.getKey();
            if (failures.containsKey(key)) {
                log.error("error reconciling '" + entry.getValue().getQueryString() + "'", failures.get(key));
                responses.put(key, new ReconciliationResponse());
            } else {
                responses.put(key, wrapCandidates(results.get(key)));
            }
        }
        return responses.build();
    }

    @Override
    public com.fasterxml.jackson.databind.node.ObjectNode proposeProperties(String typeId, int limit,
            java.util.function.Function<String, String> namer) {
        return new DataExtension(queryEndpoint::select, searchPropertyUris, namer).propose(typeId, limit);
    }

    @Override
    public com.fasterxml.jackson.databind.node.ObjectNode extend(String json,
            java.util.function.Function<String, String> namer) throws IOException {
        return new DataExtension(queryEndpoint::select, searchPropertyUris, namer).extend(json);
    }

    @Override
    public ImmutableList<SearchResultItem> suggestType(String prefix) {
        return this.queryEndpoint.suggestType(prefix, limitForSuggestion);
    }

    @Override
    public ImmutableList<SearchResultItem> suggestProperty(String prefix) {
        return this.queryEndpoint.suggestProperty(prefix, limitForSuggestion);
    }

    @Override
    public ImmutableList<SearchResultItem> suggestProperty(String prefix, String subjectTypeUri) {
        return this.queryEndpoint.suggestProperty(prefix, subjectTypeUri, limitForSuggestion);
    }

    @Override
    public String getPreviewHtmlForType(String typeUri) throws Exception {
        List<SearchResultItem> sampleInstances = this.queryEndpoint.getSampleInstances(typeUri, searchPropertyUris, LIMIT_FOR_INSTANCES_SAMPLE);
        VelocityContext context = new VelocityContext();
        context.put("typeUri", typeUri);
        context.put("instances", sampleInstances);

        return getHtmlFromTemplate("templates/type_preview.vt", context);
    }

    @Override
    public String getPreviewHtmlForProperty(String propertyUri) throws Exception {
        List<String[]> sampleInstances = this.queryEndpoint.getSampleValuesOfProperty(propertyUri, LIMIT_FOR_PROPERTY_VALUES_SAMPLE);
        VelocityContext context = new VelocityContext();
        context.put("propertyUri", propertyUri);
        context.put("instances", sampleInstances);

        return getHtmlFromTemplate("templates/property_preview.vt", context);
    }

    @Override
    public String getPreviewHtmlForEntity(String entityUri) throws Exception {
        Multimap<String, String> propertiesMap = this.queryEndpoint.getResourcePropertiesMap(previewResourceCannedQuery, entityUri);
        VelocityContext context = new VelocityContext();
        context.put("resourceUri", entityUri);
        context.put("propertiesMap", propertiesMap);

        return getHtmlFromTemplate("templates/entity_preview.vt", context);
    }

    @Override
    public String getPreviewHtmlForResource(String resourceUri) throws Exception {
        Multimap<String, String> propertiesMap = this.queryEndpoint.getResourcePropertiesMap(previewResourceCannedQuery, resourceUri);
        VelocityContext context = new VelocityContext();
        context.put("resourceUri", resourceUri);
        context.put("propertiesMap", propertiesMap);

        return getHtmlFromTemplate("templates/resource_preview.vt", context);
    }

    @Override
    public ImmutableList<SearchResultItem> suggestEntity(String prefix) {
        return this.queryEndpoint.searchForEntities(prefix, searchPropertyUris, limitForSuggestion);
    }

    @Override
    public void writeAsJson(JsonGenerator writer, boolean saveMode) throws JsonGenerationException, IOException {
        writer.writeStartObject();
        writer.writeStringField("type", "rdf");
        writer.writeStringField("id", this.getId());
        writer.writeStringField("name", this.getName());
        writer.writeNumberField("matchThreshold", this.matchThreshold);
        writer.writeFieldName("searchPropertyUris");
        writer.writeStartArray();
        for (String uri : this.searchPropertyUris) {
            writer.writeString(uri);
        }
        writer.writeEndArray();
        writer.writeFieldName("endpoint");
        this.queryEndpoint.write(writer);
        writer.writeEndObject();
    }

    @Override
    public void save(FileOutputStream out) throws IOException {
        queryEndpoint.save(this.getId(), out);
    }

    @Override
    public void initialize(FileInputStream in) {
        queryEndpoint.initialize(in);
    }

    protected String getHtmlFromTemplate(String templatePath, VelocityContext context) throws Exception {
        StringWriter writer = new StringWriter();
        InputStream in = this.getClass().getClassLoader().getResourceAsStream(templatePath);

        VelocityEngine templateEngine = new VelocityEngine();
        templateEngine.init();

        templateEngine.evaluate(context, writer, "rdf-reconcile-extension", new InputStreamReader(in));
        writer.close();
        String html = writer.toString();
        return html;
    }

    private ReconciliationResponse wrapCandidates(List<ReconciliationCandidate> candidates) {
        ReconciliationResponse response = new ReconciliationResponse();
        response.setResults(candidates);
        return response;
    }

    private static final int LIMIT_FOR_INSTANCES_SAMPLE = 5;
    private static final int LIMIT_FOR_PROPERTY_VALUES_SAMPLE = 5;
    //private static final int LIMIT_FOR_RESOURCE_PREVIEW = 15;
    private static final int LIMIT_FOR_SUGGESTION = 40;

    private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
}