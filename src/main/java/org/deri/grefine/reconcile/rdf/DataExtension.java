package org.deri.grefine.reconcile.rdf;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.apache.jena.query.QuerySolution;
import org.apache.jena.query.ResultSet;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.RDFNode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Data extension and property proposals of the reconciliation API. */
public class DataExtension {

    private static final Pattern IRI = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*:[^\\x00-\\x20<>\"{}|^`\\\\]*");
    private static final String XSD = "http://www.w3.org/2001/XMLSchema#";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final int SAMPLE_SIZE = 100;

    private final Function<String, ResultSet> sparql;
    private final List<String> labelUris;
    private final Function<String, String> namer;

    public DataExtension(Function<String, ResultSet> sparql, List<String> labelUris, Function<String, String> namer) {
        this.sparql = sparql;
        this.labelUris = labelUris;
        this.namer = namer;
    }

    public ObjectNode propose(String type, int limit) {
        ObjectNode response = MAPPER.createObjectNode();
        response.put("type", type == null ? "" : type);
        response.put("limit", limit);
        ArrayNode properties = response.putArray("properties");
        boolean typed = type != null && !type.isEmpty();
        if (typed && !isIri(type)) {
            return response;
        }
        //sample some instances first: filtering every typed resource times out on large endpoints
        boolean found = typed && addProperties(properties,
                "SELECT DISTINCT ?p WHERE { { SELECT ?s WHERE { ?s a <" + type + "> } LIMIT " + SAMPLE_SIZE
                        + " } ?s ?p ?o } LIMIT " + limit);
        if (!found && !type.contains("#")) {
            //the type may be a namespace, with instances of type#Something
            addProperties(properties, "SELECT DISTINCT ?p WHERE { ?s a ?t ; ?p ?o . FILTER (STR(?t) = \"" + type
                    + "\" || STRSTARTS(STR(?t), \"" + type + "#\")) } LIMIT " + limit);
        }
        return response;
    }

    private boolean addProperties(ArrayNode properties, String query) {
        ResultSet rs = sparql.apply(query);
        while (rs.hasNext()) {
            String uri = rs.next().getResource("p").getURI();
            properties.addObject().put("id", uri).put("name", namer.apply(uri));
        }
        return properties.size() > 0;
    }

    public ObjectNode extend(String json) throws IOException {
        JsonNode request = MAPPER.readTree(json);
        List<String> ids = new ArrayList<String>();
        for (JsonNode id : request.path("ids")) {
            ids.add(id.asText());
        }
        List<String> pids = new ArrayList<String>();
        for (JsonNode property : request.path("properties")) {
            pids.add(property.path("id").asText());
        }

        // id -> property -> value node -> label (null until one is found)
        Map<String, Map<String, Map<RDFNode, String>>> found = new LinkedHashMap<>();
        String subjects = values(ids);
        String predicates = values(pids);
        if (!subjects.isEmpty() && !predicates.isEmpty()) {
            String labels = values(labelUris);
            String query = "SELECT ?s ?p ?o ?label WHERE { VALUES ?s { " + subjects + "} VALUES ?p { " + predicates
                    + "} ?s ?p ?o . " + (labels.isEmpty() ? "" : "OPTIONAL { VALUES ?lp { " + labels + "} ?o ?lp ?label } ") + "}";
            ResultSet rs = sparql.apply(query);
            while (rs.hasNext()) {
                QuerySolution row = rs.next();
                RDFNode o = row.get("o");
                if (o.isAnon()) {
                    continue;
                }
                Map<RDFNode, String> objects = found
                        .computeIfAbsent(row.getResource("s").getURI(), k -> new LinkedHashMap<>())
                        .computeIfAbsent(row.getResource("p").getURI(), k -> new LinkedHashMap<>());
                Literal label = row.contains("label") ? row.getLiteral("label") : null;
                // prefer English or untagged labels
                if (label != null && (objects.get(o) == null || label.getLanguage().isEmpty() || label.getLanguage().equals("en"))) {
                    objects.put(o, label.getLexicalForm());
                } else if (!objects.containsKey(o)) {
                    objects.put(o, null);
                }
            }
        }

        ObjectNode response = MAPPER.createObjectNode();
        ArrayNode meta = response.putArray("meta");
        for (String pid : pids) {
            meta.addObject().put("id", pid).put("name", namer.apply(pid));
        }
        ObjectNode rows = response.putObject("rows");
        for (String id : ids) {
            ObjectNode row = rows.putObject(id);
            for (String pid : pids) {
                ArrayNode cells = row.putArray(pid);
                if (found.containsKey(id) && found.get(id).containsKey(pid)) {
                    for (Map.Entry<RDFNode, String> value : found.get(id).get(pid).entrySet()) {
                        addValue(cells.addObject(), value.getKey(), value.getValue());
                    }
                }
            }
        }
        return response;
    }

    private void addValue(ObjectNode cell, RDFNode node, String label) {
        if (node.isURIResource()) {
            String uri = node.asResource().getURI();
            cell.put("id", uri).put("name", label != null ? label : namer.apply(uri));
            return;
        }
        String text = node.asLiteral().getLexicalForm();
        String datatype = node.asLiteral().getDatatypeURI();
        String type = datatype != null && datatype.startsWith(XSD) ? datatype.substring(XSD.length()) : "";
        try {
            switch (type) {
                case "integer": case "int": case "long": case "short": case "nonNegativeInteger": case "positiveInteger":
                    cell.put("int", Long.parseLong(text));
                    return;
                case "decimal": case "double": case "float":
                    double d = Double.parseDouble(text);
                    if (Double.isFinite(d)) {
                        cell.put("float", d);
                        return;
                    }
                    break;
                case "boolean":
                    cell.put("bool", text.equals("true") || text.equals("1"));
                    return;
                case "date":
                    cell.put("date", LocalDate.parse(text) + "T00:00:00Z");
                    return;
                case "dateTime":
                    try {
                        cell.put("date", OffsetDateTime.parse(text).toString());
                    } catch (DateTimeParseException noZone) {
                        cell.put("date", LocalDateTime.parse(text) + "Z");
                    }
                    return;
                default:
                    break;
            }
        } catch (NumberFormatException | DateTimeParseException e) {
            // malformed literals are passed on as strings
        }
        cell.put("str", text);
    }

    private static boolean isIri(String value) {
        return IRI.matcher(value).matches();
    }

    /** Space-separated IRIs for a VALUES block; anything that is not a safe IRI is left out. */
    private static String values(List<String> iris) {
        StringBuilder out = new StringBuilder();
        for (String iri : iris) {
            if (isIri(iri)) {
                out.append('<').append(iri).append("> ");
            }
        }
        return out.toString();
    }
}
