package org.quattor.pan;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import org.quattor.pan.output.Formatter;
import org.quattor.pan.output.DepxFormatter;
import org.quattor.pan.output.DepxGzipFormatter;
import org.quattor.pan.tasks.FinalResult;
import org.quattor.pan.utils.TestUtils;

public class GlobalVariableTraceIntegrationTest {
    @Test public void nonDepxSelectedTraceDoesNotWriteVariableStream() throws Exception {
        ResultsFormatter formatter = new ResultsFormatter();
        File output = outputDirectory();
        CompilerOptions options = new CompilerOptions(null, null, 1000, 50,
                Collections.<Formatter>singleton(formatter), output,
                Collections.singletonList(new File(TestUtils.getTestdir(), "global_variable_trace")),
                CompilerOptions.DeprecationWarnings.OFF, null, null, null, 1, "selected_a", "*");
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        PrintStream previous = System.err;
        try {
            System.setErr(new PrintStream(stderr, true, "UTF-8"));
            assertNull(Compiler.run(options, Collections.singletonList("selected_a"), null).formatErrors());
        } finally { System.setErr(previous); }
        assertFalse(stderr.toString("UTF-8").contains("PAN_GLOBAL_TRACE "));
        assertFalse(new File(output, "trace.log").exists());
    }

    private JsonObject profile(JsonObject document, String name) {
        for (JsonElement value : document.getAsJsonArray("profiles")) {
            JsonObject profile = value.getAsJsonObject();
            if (name.equals(profile.get("name").getAsString())) return profile;
        }
        throw new AssertionError("Missing profile " + name);
    }

    private CompilerResults compileDepx(File output, String root, String objectGlob,
            String variableGlob, String object) throws Exception {
        CompilerOptions options = new CompilerOptions(null, null, 1000, 50,
                new java.util.HashSet<Formatter>(Arrays.<Formatter>asList(
                        DepxFormatter.getInstance(), DepxGzipFormatter.getInstance())), output,
                Collections.singletonList(new File(TestUtils.getTestdir(), root)),
                CompilerOptions.DeprecationWarnings.OFF, null, null, null, 1,
                objectGlob, variableGlob);
        return Compiler.run(options, Collections.singletonList(object), Collections.<File>emptyList());
    }

    private JsonObject readDepx(File output, String name) throws Exception {
        return new JsonParser().parse(new String(Files.readAllBytes(new File(output, name + ".depx").toPath()),
                StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test public void depxArtifactsPreserveIndependentProfilesAndOccurrences() throws Exception {
        File output = new File(TestUtils.getTmpdir(), "depx-global-trace-artifacts");
        assertTrue(output.isDirectory() || output.mkdirs());
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        PrintStream previous = System.err;
        try {
            System.setErr(new PrintStream(stderr, true, "UTF-8"));
            assertNull(compileDepx(output, "depx", "trace_*", null, "trace_context").formatErrors());
        } finally { System.setErr(previous); }
        assertFalse(stderr.toString("UTF-8").contains("PAN_GLOBAL_TRACE "));
        File plain = new File(output, "trace_context.depx");
        byte[] bytes = Files.readAllBytes(plain.toPath());
        ByteArrayOutputStream uncompressed = new ByteArrayOutputStream();
        try (GZIPInputStream input = new GZIPInputStream(Files.newInputStream(
                new File(output, "trace_context.depx.gz").toPath()))) {
            byte[] buffer = new byte[4096];
            for (int count; (count = input.read(buffer)) != -1;) uncompressed.write(buffer, 0, count);
        }
        assertArrayEquals(bytes, uncompressed.toByteArray());
        JsonObject document = new JsonParser().parse(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        for (String name : new String[] {"trace_context", "trace_external"}) {
            JsonObject profile = profile(document, name);
            assertEquals(1, profile.get("execution_order_version").getAsInt());
            java.util.Set<Long> orders = new java.util.HashSet<Long>();
            long previousOrder = 0;
            for (JsonElement value : profile.getAsJsonArray("occurrences")) {
                long order = value.getAsJsonObject().get("execution_order").getAsLong();
                assertTrue(order > previousOrder);
                assertTrue(orders.add(order));
                previousOrder = order;
            }
            JsonObject trace = profile.getAsJsonObject("global_trace");
            assertEquals("*", trace.get("variable_glob").getAsString());
            assertTrue(trace.get("selected").getAsBoolean());
            assertTrue(trace.get("complete").getAsBoolean());
            JsonArray events = trace.getAsJsonArray("events");
            assertTrue(events.size() > 0);
            int sequence = 0;
            previousOrder = 0;
            for (JsonElement value : events) {
                JsonObject event = value.getAsJsonObject();
                long order = event.get("execution_order").getAsLong();
                assertTrue(order > previousOrder);
                assertTrue(orders.add(order));
                previousOrder = order;
                assertEquals(++sequence, event.get("sequence").getAsInt());
                assertEquals(name, event.get("object").getAsString());
                if (!event.get("occurrence").isJsonNull()) {
                    assertTrue(event.get("occurrence").getAsInt() < profile.getAsJsonArray("occurrences").size());
                    assertTrue(order > profile.getAsJsonArray("occurrences")
                            .get(event.get("occurrence").getAsInt()).getAsJsonObject().get("execution_order").getAsLong());
                }
            }
            assertTrue(events.get(0).getAsJsonObject().get("occurrence").isJsonNull());
            for (long order = 1; order <= orders.size(); order++) assertTrue(orders.contains(order));
        }
        JsonArray rootEvents = profile(document, "trace_context").getAsJsonObject("global_trace").getAsJsonArray("events");
        List<Integer> repeated = new ArrayList<Integer>();
        List<Integer> createParents = new ArrayList<Integer>();
        List<Integer> createChildren = new ArrayList<Integer>();
        List<Long> parentReadOrders = new ArrayList<Long>();
        List<Long> childReadOrders = new ArrayList<Long>();
        boolean function = false, includeExpression = false;
        for (JsonElement value : rootEvents) {
            JsonObject event = value.getAsJsonObject();
            if ("read".equals(event.get("action").getAsString())
                    && "ROOT_GLOBAL".equals(event.get("variable").getAsString())) {
                if ("trace_structure".equals(event.get("template").getAsString())) {
                    createParents.add(event.get("occurrence").getAsInt());
                    parentReadOrders.add(event.get("execution_order").getAsLong());
                } else if ("trace_structure_leaf".equals(event.get("template").getAsString())) {
                    createChildren.add(event.get("occurrence").getAsInt());
                    childReadOrders.add(event.get("execution_order").getAsLong());
                }
            }
            if ("trace_global_repeat".equals(event.get("template").getAsString())
                    && "ROOT_GLOBAL".equals(event.get("variable").getAsString())) {
                repeated.add(event.get("occurrence").getAsInt());
            }
            if ("trace_functions".equals(event.get("template").getAsString())
                    && "ROOT_GLOBAL".equals(event.get("variable").getAsString())) {
                assertTrue(event.get("occurrence").isJsonNull());
                function = true;
            }
            if ("TARGET".equals(event.get("variable").getAsString())
                    && "read".equals(event.get("action").getAsString())) {
                assertTrue(event.get("occurrence").isJsonNull());
                includeExpression = true;
            }
        }
        assertEquals(2, repeated.size());
        assertNotEquals(repeated.get(0), repeated.get(1));
        assertEquals(4, createParents.size());
        assertEquals(2, createChildren.size());
        for (int i = 0; i < createChildren.size(); i++) {
            assertEquals(createParents.get(i * 2), createParents.get(i * 2 + 1));
            assertNotEquals(createParents.get(i * 2), createChildren.get(i));
            assertTrue(parentReadOrders.get(i * 2) < childReadOrders.get(i));
            assertTrue(childReadOrders.get(i) < parentReadOrders.get(i * 2 + 1));
            JsonObject child = profile(document, "trace_context").getAsJsonArray("occurrences")
                    .get(createChildren.get(i)).getAsJsonObject();
            assertEquals(createParents.get(i * 2).intValue(), child.get("parent").getAsInt());
        }
        assertTrue(function);
        assertTrue(includeExpression);
        JsonArray occurrences = profile(document, "trace_context").getAsJsonArray("occurrences");
        long targetRead = 0;
        List<Long> createReads = new ArrayList<Long>();
        for (JsonElement value : rootEvents) {
            JsonObject event = value.getAsJsonObject();
            if ("read".equals(event.get("action").getAsString())) {
                if ("TARGET".equals(event.get("variable").getAsString())) targetRead = event.get("execution_order").getAsLong();
                if ("STRUCTURE_TARGET".equals(event.get("variable").getAsString())) createReads.add(event.get("execution_order").getAsLong());
            }
        }
        int createsSeen = 0;
        JsonArray sites = profile(document, "trace_context").getAsJsonArray("sites");
        for (JsonElement value : occurrences) {
            JsonObject occurrence = value.getAsJsonObject();
            JsonObject site = sites.get(occurrence.get("site").getAsInt()).getAsJsonObject();
            if ("create".equals(occurrence.get("status").getAsString())) {
                assertTrue(createReads.get(createsSeen++) < occurrence.get("execution_order").getAsLong());
            } else if (!site.get("target").isJsonNull()
                    && "trace_leaf".equals(site.getAsJsonObject("target").get("name").getAsString())) {
                assertTrue(targetRead > 0 && targetRead < occurrence.get("execution_order").getAsLong());
            }
        }
        assertEquals(2, createsSeen);
        assertEquals(2, createReads.size());
    }

    @Test public void depxUnselectedProfileAndFailedBuildHaveExpectedCapturePolicy() throws Exception {
        File output = outputDirectory();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        PrintStream previous = System.err;
        try {
            System.setErr(new PrintStream(stderr, true, "UTF-8"));
            assertNull(compileDepx(output, "depx", "trace_context", "NOT_PRESENT", "trace_context").formatErrors());
        } finally { System.setErr(previous); }
        assertFalse(stderr.toString("UTF-8").contains("PAN_GLOBAL_TRACE "));
        assertFalse(new File(output, "trace.log").exists());
        JsonObject selected = profile(readDepx(output, "trace_context"), "trace_context").getAsJsonObject("global_trace");
        assertTrue(selected.get("selected").getAsBoolean());
        assertTrue(selected.get("complete").getAsBoolean());
        assertEquals(0, selected.getAsJsonArray("events").size());
        JsonObject dependency = profile(readDepx(output, "trace_context"), "trace_external").getAsJsonObject("global_trace");
        assertFalse(dependency.get("selected").getAsBoolean());
        assertTrue(dependency.get("complete").getAsBoolean());
        assertEquals(0, dependency.getAsJsonArray("events").size());
        File failed = outputDirectory();
        assertNotNull(compileDepx(failed, "global_variable_trace", "rejected", "X", "rejected").formatErrors());
        assertFalse(new File(failed, "trace.log").exists());
        assertFalse(new File(failed, "rejected.depx").exists());
        assertFalse(new File(failed, "rejected.depx.gz").exists());
    }

    @Test public void depxPreservesIndexedReadsAndExcludesLocalShadows() throws Exception {
        File output = new File(TestUtils.getTmpdir(), "depx-global-trace-artifacts");
        assertTrue(output.isDirectory() || output.mkdirs());
        assertNull(compileDepx(output, "global_variable_trace", "main", "*", "main").formatErrors());
        JsonArray events = profile(readDepx(output, "main"), "main").getAsJsonObject("global_trace").getAsJsonArray("events");
        boolean indexed = false;
        for (JsonElement value : events) {
            JsonObject event = value.getAsJsonObject();
            if ("DATA".equals(event.get("variable").getAsString()) && event.has("access_path")) {
                assertEquals(3, event.getAsJsonArray("access_path").size());
                assertEquals(20, event.getAsJsonObject("value").get("value").getAsInt());
                indexed = true;
            }
            if ("main".equals(event.get("template").getAsString())
                    && event.getAsJsonObject("location").get("begin_line").getAsInt() == 23) {
                assertNotEquals("read", event.get("action").getAsString());
            }
        }
        assertTrue(indexed);
    }
    private File outputDirectory() throws Exception {
        return Files.createTempDirectory(TestUtils.getTmpdir().toPath(), "trace-integration-").toFile();
    }

    private static class ResultsFormatter implements Formatter {
        final Map<String, String> profiles = Collections.synchronizedMap(new HashMap<String, String>());
        public URI getResultURI(String name) { return URI.create(name + ".trace-test"); }
        public String getFormatKey() { return "trace-test"; }
        public void write(FinalResult result, URI uri) { profiles.put(result.objectName, result.getRoot().toString()); }
    }

    private static class Run {
        final Map<String, String> profiles;
        final String errors;
        final List<JsonObject> events;
        Run(Map<String, String> profiles, String errors, List<JsonObject> events) {
            this.profiles = profiles;
            this.errors = errors;
            this.events = events;
        }
    }

    private Run compile(String objectGlob, String variableGlob, PrintStream stderr, String... names) throws Exception {
        ResultsFormatter formatter = new ResultsFormatter();
        File directory = new File(TestUtils.getTestdir(), "global_variable_trace");
        File output = outputDirectory();
        java.util.Set<Formatter> formats = new java.util.HashSet<Formatter>();
        formats.add(formatter);
        formats.add(DepxFormatter.getInstance());
        CompilerOptions options = new CompilerOptions(null, null, 1000, 50,
                formats, output,
                Collections.singletonList(directory), CompilerOptions.DeprecationWarnings.OFF,
                null, null, null, 4, objectGlob, variableGlob);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream previous = System.err;
        CompilerResults result;
        try {
            System.setErr(stderr == null ? new PrintStream(bytes, true, "UTF-8") : stderr);
            result = Compiler.run(options, Arrays.asList(names), Collections.<File>emptyList());
        } finally {
            System.setErr(previous);
        }
        List<JsonObject> events = new ArrayList<JsonObject>();
        assertFalse(bytes.toString("UTF-8").contains("PAN_GLOBAL_TRACE "));
        for (String name : names) {
            File artifact = new File(output, name + ".depx");
            if (!artifact.isFile()) continue;
            JsonObject traceProfile = profile(readDepx(output, name), name);
            if (!traceProfile.has("global_trace")) continue;
            for (JsonElement value : traceProfile.getAsJsonObject("global_trace").getAsJsonArray("events")) {
                events.add(value.getAsJsonObject());
            }
        }
        return new Run(new HashMap<String, String>(formatter.profiles), result.formatErrors(), events);
    }

    private static List<JsonObject> events(Run run, String variable, String action) {
        List<JsonObject> matches = new ArrayList<JsonObject>();
        for (JsonObject event : run.events) {
            if (variable.equals(event.get("variable").getAsString())
                    && action.equals(event.get("action").getAsString())) matches.add(event);
        }
        return matches;
    }

    private static JsonObject eventAt(Run run, String variable, String action, String template, int line) {
        JsonObject match = null;
        for (JsonObject event : events(run, variable, action)) {
            if (template.equals(event.get("template").getAsString())
                    && event.getAsJsonObject("location").get("begin_line").getAsInt() == line) {
                assertNull("duplicate event at " + template + ":" + line, match);
                match = event;
            }
        }
        assertNotNull("missing " + variable + " " + action + " at " + template + ":" + line, match);
        return match;
    }

    private static int firstDataValue(JsonObject snapshot) {
        return snapshot.getAsJsonArray("value").get(0).getAsJsonObject()
                .getAsJsonArray("value").get(0).getAsJsonObject().getAsJsonObject("value")
                .getAsJsonArray("value").get(0).getAsJsonObject().get("value").getAsInt();
    }

    @Test public void realTemplatesPreserveProfilesAndTraceAssignmentsReadsAndSources() throws Exception {
        Run baseline = compile(null, null, null, "main");
        Run traced = compile("main", "*", null, "main");
        assertNull(baseline.errors);
        assertEquals(baseline.errors, traced.errors);
        assertEquals(baseline.profiles, traced.profiles);
        assertEquals(1, traced.profiles.size());
        assertTrue(baseline.events.isEmpty());
        List<JsonObject> assigns = events(traced, "X", "assign");
        assertEquals(1, assigns.size());
        assertEquals("absent", assigns.get(0).getAsJsonObject("old").get("type").getAsString());
        assertEquals(2, events(traced, "X", "overwrite").get(0).getAsJsonObject("new").get("value").getAsInt());
        assertEquals(1, events(traced, "X", "skip_default").size());
        assertEquals("undef", events(traced, "U", "assign").get(1).getAsJsonObject("old").get("type").getAsString());
        assertEquals(4, events(traced, "U", "assign").get(1).getAsJsonObject("new").get("value").getAsInt());
        assertEquals("null", events(traced, "N", "assign").get(0).getAsJsonObject("new").get("type").getAsString());
        assertEquals(1, events(traced, "N", "skip_default").size());
        assertEquals("null", events(traced, "TEXT", "assign").get(0).getAsJsonObject("new").get("value").getAsString());
        assertEquals("", events(traced, "EMPTY", "assign").get(0).getAsJsonObject("new").get("value").getAsString());
        JsonObject included = events(traced, "INCLUDED", "assign").get(0);
        assertEquals("leaf", included.get("template").getAsString());
        assertTrue(included.get("template_file").getAsString().endsWith("/leaf.pan"));
        assertEquals("main", included.get("object").getAsString());
        assertTrue(included.get("object_file").getAsString().endsWith("/main.pan"));
        List<JsonObject> indexed = events(traced, "DATA", "read");
        int indexedCount = 0;
        for (JsonObject event : indexed) {
            if (event.has("access_path")) {
                indexedCount++;
                assertEquals(3, event.getAsJsonArray("access_path").size());
                assertEquals(20, event.getAsJsonObject("value").get("value").getAsInt());
            }
        }
        assertEquals(1, indexedCount);
        assertEquals(1, events(traced, "INDEX", "read").size());
        assertEquals(1, events(traced, "TARGET", "read").size());
        assertEquals(1, events(traced, "FLAG", "read").size());
        assertEquals(1, events(traced, "OFF", "read").size());
        eventAt(traced, "TARGET", "read", "main", 18);
        eventAt(traced, "FLAG", "read", "main", 21);
        eventAt(traced, "OFF", "read", "main", 22);
        eventAt(traced, "SOURCE", "read", "main", 19);
        eventAt(traced, "SOURCE", "read", "main", 21);
        eventAt(traced, "SOURCE", "read", "main", 22);
        eventAt(traced, "SOURCE", "read", "leaf", 2);
        eventAt(traced, "PATH", "read", "main", 29);
        JsonObject functionRead = eventAt(traced, "SOURCE", "read", "functions", 2);
        assertTrue(functionRead.get("template_file").getAsString().endsWith("/functions.pan"));
        for (JsonObject event : traced.events) {
            if (!"main".equals(event.get("template").getAsString())) continue;
            int line = event.getAsJsonObject("location").get("begin_line").getAsInt();
            assertFalse("skipped default or local shadow emitted a read: " + event,
                    "read".equals(event.get("action").getAsString()) && (line == 5 || line == 23));
            assertFalse("skipped branch emitted a read: " + event,
                    "read".equals(event.get("action").getAsString())
                    && ((line == 21 && "OFF".equals(event.get("variable").getAsString()))
                    || (line == 22 && "FLAG".equals(event.get("variable").getAsString()))));
        }
        int caller = 0, body = 0;
        for (JsonObject event : events(traced, "SOURCE", "read")) {
            if ("functions".equals(event.get("template").getAsString())) body++;
            if ("main".equals(event.get("template").getAsString())) caller++;
        }
        assertEquals(1, body);
        assertEquals(3, caller);
        JsonObject firstData = events(traced, "DATA", "assign").get(0).getAsJsonObject("new");
        JsonObject before = eventAt(traced, "DATA", "read", "main", 24).getAsJsonObject("value");
        JsonObject overwrite = events(traced, "DATA", "overwrite").get(0);
        JsonObject after = eventAt(traced, "DATA", "read", "main", 26).getAsJsonObject("value");
        assertEquals(10, firstDataValue(firstData));
        assertEquals(10, firstDataValue(before));
        assertEquals(10, firstDataValue(overwrite.getAsJsonObject("old")));
        assertEquals(42, firstDataValue(overwrite.getAsJsonObject("new")));
        assertEquals(42, firstDataValue(after));
    }

    @Test public void filteringSuppressesConditionalAndIncludeReads() throws Exception {
        Run baseline = compile(null, null, null, "main");
        Run filtered = compile("main", "SOURCE", null, "main");
        assertNull(filtered.errors);
        assertEquals(baseline.errors, filtered.errors);
        assertEquals(baseline.profiles, filtered.profiles);
        assertFalse(filtered.events.isEmpty());
        for (JsonObject event : filtered.events) assertEquals("SOURCE", event.get("variable").getAsString());
        assertTrue(events(filtered, "TARGET", "read").isEmpty());
        assertTrue(events(filtered, "FLAG", "read").isEmpty());
        assertTrue(events(filtered, "OFF", "read").isEmpty());
    }

    @Test public void defaultVariableGlobSelectsAllAndLogicalObjectNameIncludesNamespace() throws Exception {
        Run baseline = compile(null, null, null, "ns/qualified");
        Run traced = compile("ns/*", null, null, "ns/qualified");
        assertNull(traced.errors);
        assertEquals(baseline.errors, traced.errors);
        assertEquals(baseline.profiles, traced.profiles);
        assertEquals(1, events(traced, "FIRST", "assign").size());
        assertEquals(1, events(traced, "SECOND", "assign").size());
        for (JsonObject event : traced.events) {
            assertEquals("ns/qualified", event.get("object").getAsString());
            assertEquals("ns/qualified", event.get("template").getAsString());
            assertTrue(event.get("object_file").getAsString().endsWith("/ns/qualified.pan"));
        }
        assertTrue(compile("qualified", null, null, "ns/qualified").events.isEmpty());
    }

    @Test public void acceptedAndRejectedReplacementsMatchDisabledCompilation() throws Exception {
        for (String name : new String[] { "replacement", "rejected" }) {
            Run baseline = compile(null, null, null, name);
            Run traced = compile(name, "*", null, name);
            assertEquals(baseline.errors, traced.errors);
            assertEquals(baseline.profiles, traced.profiles);
            if ("rejected".equals(name)) {
                assertNotNull(traced.errors);
                assertTrue(events(traced, "X", "overwrite").isEmpty());
            } else {
                assertNull(traced.errors);
                assertEquals("undef", events(traced, "X", "assign").get(1).getAsJsonObject("old").get("type").getAsString());
            }
        }
    }

    @Test public void parallelObjectsEmitCompleteIsolatedSequences() throws Exception {
        String[] names = { "selected_a", "selected_b", "unselected" };
        Run baseline = compile(null, null, null, names);
        Run traced = compile("selected_*", "ITEM", null, names);
        assertNull(traced.errors);
        assertEquals(baseline.errors, traced.errors);
        assertEquals(baseline.profiles, traced.profiles);
        Map<String, Integer> sequences = new HashMap<String, Integer>();
        for (JsonObject event : traced.events) {
            String object = event.get("object").getAsString();
            assertTrue(object.startsWith("selected_"));
            assertEquals("ITEM", event.get("variable").getAsString());
            int sequence = sequences.containsKey(object) ? sequences.get(object) + 1 : 1;
            assertEquals(sequence, event.get("sequence").getAsInt());
            assertEquals(object, event.get("template").getAsString());
            assertTrue(event.get("object_file").getAsString().endsWith("/" + object + ".pan"));
            assertEquals(sequence == 1 ? "assign" : "read", event.get("action").getAsString());
            JsonObject value = event.getAsJsonObject(sequence == 1 ? "new" : "value");
            assertEquals(object.equals("selected_a") ? "a" : "b", value.get("value").getAsString());
            sequences.put(object, sequence);
        }
        assertEquals(Integer.valueOf(2), sequences.get("selected_a"));
        assertEquals(Integer.valueOf(2), sequences.get("selected_b"));
        assertEquals(2, sequences.size());
    }

    @Test public void stderrFailureDoesNotAlterSuccessfulCompilation() throws Exception {
        Run baseline = compile(null, null, null, "selected_a");
        PrintStream broken = new PrintStream(new ByteArrayOutputStream()) {
            @Override public void println(String text) { throw new IllegalStateException("failed"); }
        };
        Run traced = compile("selected_a", "*", broken, "selected_a");
        assertNull(traced.errors);
        assertEquals(baseline.errors, traced.errors);
        assertEquals(baseline.profiles, traced.profiles);
    }
}
