package org.quattor.ant;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.tools.ant.BuildException;
import org.apache.tools.ant.IntrospectionHelper;
import org.apache.tools.ant.Project;
import org.apache.tools.ant.taskdefs.Taskdef;
import org.apache.tools.ant.types.FileSet;
import org.apache.tools.ant.types.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.quattor.pan.CompilerOptions;
import org.quattor.pan.utils.TestUtils;

public class GlobalVariableTracingTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder(TestUtils.getTmpdir());

    @Test public void batchedAntCompilationKeepsIndependentDepxTraces() throws Exception {
        File output = temporary.newFolder();
        File templates = new File(TestUtils.getTestdir(), "global_variable_trace");
        Project project = new Project();
        project.init();
        PanCompilerTask task = new PanCompilerTask();
        task.setProject(project);
        task.setOutputDir(output);
        task.setFormats("depx");
        task.setBatchSize(1);
        task.setCheckDependencies(false);
        task.setTraceObjectGlob("selected_*");
        task.setTraceVariableGlob("ITEM");
        FileSet files = new FileSet();
        files.setDir(templates);
        files.setIncludes("selected_a.pan,selected_b.pan");
        task.addConfiguredFileSet(files);
        task.addConfiguredPath(new Path(project, templates.getAbsolutePath()));
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        PrintStream previous = System.err;
        try {
            System.setErr(new PrintStream(stderr, true, "UTF-8"));
            task.execute();
        } finally {
            System.setErr(previous);
        }
        assertFalse(stderr.toString("UTF-8").contains("PAN_GLOBAL_TRACE"));
        assertFalse(new File(output, "trace.log").exists());
        for (String name : new String[] {"selected_a", "selected_b"}) {
            JsonObject document = new JsonParser().parse(new String(Files.readAllBytes(
                    new File(output, name + ".depx").toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject profile = null;
            for (JsonElement value : document.getAsJsonArray("profiles")) {
                if (name.equals(value.getAsJsonObject().get("name").getAsString())) profile = value.getAsJsonObject();
            }
            assertNotNull(profile);
            JsonObject trace = profile.getAsJsonObject("global_trace");
            assertTrue(trace.get("selected").getAsBoolean());
            assertTrue(trace.get("complete").getAsBoolean());
            JsonArray events = trace.getAsJsonArray("events");
            assertEquals(2, events.size());
            Set<Long> orders = new HashSet<Long>();
            for (JsonElement occurrence : profile.getAsJsonArray("occurrences")) {
                assertTrue(orders.add(occurrence.getAsJsonObject().get("execution_order").getAsLong()));
            }
            long previousOrder = 0;
            int sequence = 0;
            for (JsonElement value : events) {
                JsonObject event = value.getAsJsonObject();
                assertEquals(name, event.get("object").getAsString());
                assertEquals("ITEM", event.get("variable").getAsString());
                assertEquals(++sequence, event.get("sequence").getAsInt());
                long order = event.get("execution_order").getAsLong();
                assertTrue(order > previousOrder);
                assertTrue(orders.add(order));
                previousOrder = order;
                assertEquals(sequence == 1 ? "assign" : "read", event.get("action").getAsString());
                assertEquals(name.endsWith("a") ? "a" : "b",
                        event.getAsJsonObject(sequence == 1 ? "new" : "value").get("value").getAsString());
            }
            for (long order = 1; order <= orders.size(); order++) assertTrue(orders.contains(order));
        }
    }

    @Test public void antRejectsRemovedTransportAttributesAndTaskRegistration() {
        Project project = new Project();
        project.init();
        PanCompilerTask task = new PanCompilerTask();
        task.setProject(project);
        IntrospectionHelper helper = IntrospectionHelper.getHelper(project, PanCompilerTask.class);
        for (String attribute : new String[] {"traceFile", "traceSessionRef"}) {
            try {
                helper.setAttribute(project, task, attribute, "true");
                fail("Ant accepted removed attribute " + attribute);
            } catch (BuildException expected) {
                assertTrue(expected.getMessage().toLowerCase().contains(attribute.toLowerCase()));
            }
        }
        Taskdef definition = new Taskdef();
        definition.setProject(project);
        definition.setResource("org/quattor/ant/panc-ant.xml");
        definition.execute();
        assertNotNull(project.createTask("panc"));
        assertNull(project.createTask("panc-trace-session"));
    }

    @Test public void antGlobSelectionUsesCompilerOptions() {
        PanCompilerTask task = new PanCompilerTask();
        task.setFormats("none");
        task.setTraceObjectGlob("site/[x].?*");
        task.setTraceVariableGlob("a.[x]?*");
        CompilerOptions options = task.createCompilerOptions();
        assertTrue(options.isGlobalVariableTraceEnabled("site/[x].a/host"));
        assertFalse(options.isGlobalVariableTraceEnabled("site/x.a/host"));
        assertTrue(options.getGlobalVariableTracePattern().matcher("a.[x]/b").matches());
        assertFalse(options.getGlobalVariableTracePattern().matcher("a.x/b").matches());
    }

    @Test public void antRejectsEmptyGlobsWithAttributeName() {
        for (String name : new String[] {"traceObjectGlob", "traceVariableGlob"}) {
            PanCompilerTask task = new PanCompilerTask();
            task.setFormats("none");
            if (name.equals("traceObjectGlob")) task.setTraceObjectGlob("");
            else task.setTraceVariableGlob("");
            try {
                task.execute();
                fail("Expected invalid attribute");
            } catch (BuildException e) {
                assertTrue(e.getMessage().contains(name));
            }
        }
    }
}
