package org.quattor.pan.ttemplate;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.regex.Pattern;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import org.quattor.pan.dml.data.LongProperty;
import org.quattor.pan.dml.data.StringProperty;
import org.quattor.pan.dml.data.Element;
import org.quattor.pan.dml.data.ListResource;
import org.quattor.pan.dml.data.Resource;
import org.quattor.pan.dml.operators.SimpleVariable;
import org.quattor.pan.statement.VariableStatement;
import org.quattor.pan.Compiler;
import org.quattor.pan.CompilerOptions;
import java.util.Collections;
import org.quattor.pan.utils.Term;
import org.quattor.pan.output.DepxFormatter;
import org.quattor.pan.output.Formatter;

public class GlobalVariableTraceTest {
    private static class NeverRenderList extends ListResource {
        @Override public Resource.Iterator iterator() { fail("snapshot rendered value"); return null; }
        @Override public String toString() { fail("value rendered as text"); return null; }
    }

    private static class NoSnapshotContext extends BuildContext {
        NoSnapshotContext(String objectGlob, String variableGlob) throws Exception {
            this(objectGlob, variableGlob, true);
        }
        NoSnapshotContext(String objectGlob, String variableGlob, boolean depx) throws Exception {
            super(new Compiler(new CompilerOptions(null, null, 1000, 50,
                    depx ? Collections.<Formatter>singleton(DepxFormatter.getInstance()) : Collections.<Formatter>emptySet(),
                    depx ? new File(System.getProperty("user.dir")) : null, Collections.<File>emptyList(),
                    CompilerOptions.DeprecationWarnings.OFF, null, null, null, 1,
                    objectGlob, variableGlob), Collections.<String>emptyList(), Collections.<File>emptyList()),
                    new Template("object"));
        }
        @Override public JsonObject snapshotGlobalVariableTraceValue(Element value) {
            fail("snapshot requested");
            return null;
        }
    }

    @Test public void disabledAndNonmatchingObjectsAvoidTracerAndValueRendering() throws Exception {
        Field field = BuildContext.class.getDeclaredField("globalVariableTrace");
        field.setAccessible(true);
        for (String objectGlob : new String[] { null, "other" }) {
            NoSnapshotContext context = new NoSnapshotContext(objectGlob, "*");
            assertNull(field.get(context));
            NeverRenderList value = new NeverRenderList();
            context.setGlobalVariable("VALUE", value, false);
            assertNotNull(new SimpleVariable(new SourceRange(1, 1, 1, 1), "VALUE", false).execute(context));
            VariableStatement.getInstance(new SourceRange(1, 1, 1, 1), "VALUE",
                    LongProperty.getInstance(1), true, true).execute(context);
        }
    }

    @Test public void nonmatchingVariableAvoidsValueRendering() throws Exception {
        NoSnapshotContext context = new NoSnapshotContext("object", "selected");
        Field field = BuildContext.class.getDeclaredField("globalVariableTrace");
        field.setAccessible(true);
        assertNotNull(field.get(context));
        context.setGlobalVariable("VALUE", new NeverRenderList(), false);
        assertNotNull(new SimpleVariable(new SourceRange(1, 1, 1, 1), "VALUE", false).execute(context));
        VariableStatement.getInstance(new SourceRange(1, 1, 1, 1), "VALUE",
                LongProperty.getInstance(1), true, true).execute(context);
    }

    @Test public void globMatchesEntireLogicalName() {
        Pattern pattern = GlobalVariableTrace.compileGlob("node/*/x?");
        assertTrue(pattern.matcher("node/a/b/xz").matches());
        assertFalse(pattern.matcher("prefix/node/a/xz").matches());
        assertFalse(pattern.matcher("node/a/x").matches());
        assertTrue(GlobalVariableTrace.compileGlob("**").matcher("a\nb/c").matches());
        assertFalse(GlobalVariableTrace.compileGlob("A*").matcher("abc").matches());
        assertTrue(GlobalVariableTrace.compileGlob("?").matcher("\ud83d\ude00").matches());
        assertFalse(GlobalVariableTrace.compileGlob("?").matcher("ab").matches());
    }

    @Test public void globTreatsRegexSyntaxLiterally() {
        Pattern pattern = GlobalVariableTrace.compileGlob("a.[x]{y}\\+");
        assertTrue(pattern.matcher("a.[x]{y}\\+").matches());
        assertFalse(pattern.matcher("abxxy\\").matches());
    }

    @Test(expected = IllegalArgumentException.class)
    public void emptyGlobIsRejected() { GlobalVariableTrace.compileGlob(""); }

    @Test public void capturesTypedEventsWithSourcesAndSequence() throws Exception {
        Template object = new Template(new File("/tmp/trace/object.pan"), null,
                Template.TemplateType.OBJECT, "object", null);
        Template caller = new Template(new File("/tmp/trace/included.pan"), null,
                Template.TemplateType.ORDINARY, "included", null);
        GlobalVariableTraceCapture.Builder capture = new GlobalVariableTraceCapture.Builder("*", "var*", true, 10, 10000);
        GlobalVariableTrace trace = new GlobalVariableTrace(object, GlobalVariableTrace.compileGlob("var*"), capture);
        assertTrue(trace.matchesVariable("variable"));
        assertFalse(trace.matchesVariable("other"));
        trace.read(caller, new SourceRange(1, 2, 3, 4), "variable",
                new Term[] { StringProperty.getInstance("a\n\\b"), LongProperty.getInstance(2) },
                TraceValueWriter.snapshot(StringProperty.getInstance("line\nvalue")));
        trace.write(caller, null, "variable", "overwrite", false, true,
                TraceValueWriter.snapshot(null), TraceValueWriter.snapshot(LongProperty.getInstance(5)));
        JsonObject read = new JsonParser().parse(capture.snapshot().getEvents().get(0)).getAsJsonObject();
        assertEquals("pan-global-trace", read.get("format").getAsString());
        assertEquals(1, read.get("version").getAsInt());
        assertEquals(1, read.get("sequence").getAsInt());
        assertEquals("object", read.get("object").getAsString());
        assertEquals("/tmp/trace/object.pan", read.get("object_file").getAsString());
        assertEquals("included", read.get("template").getAsString());
        assertEquals("/tmp/trace/included.pan", read.get("template_file").getAsString());
        assertEquals(2, read.getAsJsonObject("location").get("begin_column").getAsInt());
        assertEquals("a\n\\b", read.getAsJsonArray("access_path").get(0).getAsJsonObject().get("value").getAsString());
        assertEquals(2, read.getAsJsonArray("access_path").get(1).getAsJsonObject().get("value").getAsInt());
        assertEquals("line\nvalue", read.getAsJsonObject("value").get("value").getAsString());
        JsonObject write = new JsonParser().parse(capture.snapshot().getEvents().get(1)).getAsJsonObject();
        assertEquals(2, write.get("sequence").getAsInt());
        assertTrue(write.get("location").isJsonNull());
        assertEquals("absent", write.getAsJsonObject("old").get("type").getAsString());
        assertTrue(write.get("final").getAsBoolean());
    }

    @Test public void captureStopsDemandingPayloadAfterSaturation() throws Exception {
        GlobalVariableTraceCapture.Builder capture = new GlobalVariableTraceCapture.Builder("*", "*", true, 1, 10000);
        Template object = new Template("object");
        GlobalVariableTrace trace = new GlobalVariableTrace(object, GlobalVariableTrace.compileGlob("*"), capture);
        trace.read(object, null, "x", null, TraceValueWriter.snapshot(LongProperty.getInstance(1)));
        assertFalse(trace.needsPayload());
        trace.drop();
        assertEquals(1, capture.snapshot().getEvents().size());
        assertEquals(1, capture.snapshot().getDroppedEvents());
        JsonObject event = new JsonParser().parse(capture.snapshot().getEvents().get(0)).getAsJsonObject();
        assertEquals(1, event.get("sequence").getAsInt());
        assertEquals(1, event.get("execution_order").getAsInt());
    }

    @Test public void selectedWithoutDepxAvoidsTracerAndValueRendering() throws Exception {
        NoSnapshotContext context = new NoSnapshotContext("object", "*", false);
        Field field = BuildContext.class.getDeclaredField("globalVariableTrace");
        field.setAccessible(true);
        assertNull(field.get(context));
        context.setGlobalVariable("VALUE", new NeverRenderList(), false);
        assertNotNull(new SimpleVariable(new SourceRange(1, 1, 1, 1), "VALUE", false).execute(context));
        VariableStatement.getInstance(new SourceRange(1, 1, 1, 1), "VALUE",
                LongProperty.getInstance(1), true, true).execute(context);
    }

    @Test public void depxCaptureTracksActiveOccurrenceAndFilteredProfiles() throws Exception {
        CompilerOptions options = new CompilerOptions(null, null, 1000, 50,
                Collections.<Formatter>singleton(DepxFormatter.getInstance()), new File(System.getProperty("user.dir")),
                Collections.<File>emptyList(), CompilerOptions.DeprecationWarnings.OFF, null, null, null, 1,
                "object", "x");
        Compiler compiler = new Compiler(options, Collections.<String>emptyList(), Collections.<File>emptyList());
        BuildContext context = new BuildContext(compiler, new Template("object"));
        int previous = context.enterIncludeTrace(new Template("child"), null, IncludeTrace.Status.EXECUTED);
        context.setCurrentTemplate(new Template("definition"));
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        PrintStream original = System.err;
        try {
            System.setErr(new PrintStream(stderr, true, "UTF-8"));
            context.traceGlobalVariableRead("x", null, null, LongProperty.getInstance(1));
        } finally { System.setErr(original); }
        assertEquals("", stderr.toString("UTF-8"));
        context.leaveIncludeTrace(previous);
        context.traceGlobalVariableRead("x", null, null, LongProperty.getInstance(2));
        GlobalVariableTraceCapture capture = context.getGlobalVariableTraceCapture();
        assertTrue(capture.isSelected());
        assertEquals(2, capture.getEvents().size());
        JsonParser parser = new JsonParser();
        assertEquals(0, parser.parse(capture.getEvents().get(0)).getAsJsonObject().get("occurrence").getAsInt());
        assertEquals("definition", parser.parse(capture.getEvents().get(0)).getAsJsonObject().get("template").getAsString());
        assertTrue(parser.parse(capture.getEvents().get(1)).getAsJsonObject().get("occurrence").isJsonNull());
        BuildContext filtered = new BuildContext(compiler, new Template("other"));
        assertFalse(filtered.getGlobalVariableTraceCapture().isSelected());
        assertFalse(filtered.isGlobalVariableTraceSelected("x"));
        assertTrue(filtered.getGlobalVariableTraceCapture().getEvents().isEmpty());
    }
}
