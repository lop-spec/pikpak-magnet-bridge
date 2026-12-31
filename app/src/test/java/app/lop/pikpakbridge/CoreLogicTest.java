package app.lop.pikpakbridge;

import app.lop.pikpakbridge.core.MagnetMatcher;
import app.lop.pikpakbridge.core.PikPakParser;
import app.lop.pikpakbridge.model.Candidate;
import app.lop.pikpakbridge.model.PFile;
import app.lop.pikpakbridge.util.Devalue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class CoreLogicTest {
    @Test
    public void testShareUrlAndMagnetExtraction() {
        List<PikPakParser.ShareRef> refs = PikPakParser.extractShareLinks(
                "学习资料 https://mypikpak.com/s/VPk1234567890abcdEFGH?pwd=8a3k 提取码：8a3k");
        assertEquals(1, refs.size());
        assertEquals("VPk1234567890abcdEFGH", refs.get(0).sid);
        assertEquals("8a3k", refs.get(0).passCode);

        List<String> mags = PikPakParser.extractDirectMagnets("看这个 magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=test 。");
        assertEquals(1, mags.size());
        assertTrue(mags.get(0).startsWith("magnet:?xt=urn:btih:0123456789abcdef"));
    }

    private static class TableBuilder {
        final List<Object> rows = new ArrayList<>();
        int str(String s) { rows.add(s); return rows.size() - 1; }
        int obj(JSONObject o) { rows.add(o); return rows.size() - 1; }
        int arr(JSONArray a) { rows.add(a); return rows.size() - 1; }
        void set(int idx, Object o) { rows.set(idx, o); }
        JSONArray build() { JSONArray a = new JSONArray(); for (Object r : rows) a.put(r); return a; }
    }

    @Test
    public void testDevalueAndFolderChildren() throws Exception {
        TableBuilder b = new TableBuilder();
        b.rows.add(new JSONObject()); // 0 -> {"data": 1}
        b.rows.add(new JSONObject()); // 1 -> data map {"$meta":..., "$children":...}

        int sOk = b.str("OK");
        int sKindF = b.str("drive#folder");
        int sKindFile = b.str("drive#file");
        int sRootId = b.str("ROOT_ID");
        int sRootName = b.str("RootDir");
        int sExt = b.str(".mp4");
        int sHash = b.str("HASH");
        int sChildName = b.str("lesson01.mp4");
        int sChildSize = b.str("123456");

        int iChildItem = b.obj(new JSONObject().put("kind", sKindFile).put("id", sRootId + 1).put("name", sChildName).put("parent_id", sRootId).put("size", sChildSize).put("hash", sHash).put("file_extension", sExt));
        // fix child id distinct string:
        int sChildId = b.str("VID_ID");
        b.set(iChildItem, new JSONObject().put("kind", sKindFile).put("id", sChildId).put("name", sChildName).put("parent_id", sRootId).put("size", sChildSize).put("hash", sHash).put("file_extension", sExt));

        int iRootItem = b.obj(new JSONObject().put("kind", sKindF).put("id", sRootId).put("name", sRootName).put("parent_id", sOk).put("size", sChildSize));
        int aRootFiles = b.arr(new JSONArray().put(iRootItem));
        int aChildFiles = b.arr(new JSONArray().put(iChildItem));
        int iRootMeta = b.obj(new JSONObject().put("title", sRootName).put("share_status", sOk).put("files", aRootFiles));
        int iChildList = b.obj(new JSONObject().put("share_status", sOk).put("files", aChildFiles));

        b.set(1, new JSONObject().put("$meta", iRootMeta).put("$children", iChildList));
        b.set(0, new JSONObject().put("data", 1));

        JSONArray table = b.build();
        Map<String, Object> rootMap = Devalue.asMap(new Devalue(table).resolveRoot());
        assertNotNull(rootMap);
        Map<String, Object> dataMap = Devalue.asMap(rootMap.get("data"));
        assertNotNull(dataMap);
        List<Object> fs = Devalue.asList(Devalue.asMap(dataMap.get("$children")).get("files"));
        assertEquals(1, fs.size());
        assertEquals("lesson01.mp4", Devalue.asMap(fs.get(0)).get("name"));

        String html = "<html><body><script>" + table.toString() + "</script></body></html>";
        Method m = PikPakParser.class.getDeclaredMethod("parseLevelHtml", String.class, String.class);
        m.setAccessible(true);
        Object lr = m.invoke(null, html, null);
        Field fld = lr.getClass().getField("children");
        @SuppressWarnings("unchecked")
        List<PFile> children = (List<PFile>) fld.get(lr);
        assertEquals(1, children.size());
        assertEquals("lesson01.mp4", children.get(0).name);
        assertEquals(123456L, children.get(0).size);
    }

    @Test
    public void testSimilarityAndMagnetBuild() throws Exception {
        String m = MagnetMatcher.buildMagnet("0123456789ABCDEF0123456789ABCDEF01234567", "hello world.mp4");
        assertTrue(m.startsWith("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"));
        assertTrue(m.contains("dn=hello%20world.mp4"));
        Method s = MagnetMatcher.class.getDeclaredMethod("similarity", String.class, String.class);
        s.setAccessible(true);
        int sc = (int) s.invoke(null, "Blender Masterclass.mp4", "Blender Masterclass Learn 3D");
        assertTrue(sc > 50);
    }

    @Test
    public void testRealApibayFileListExactByteMatch() throws Exception {
        String sample = "[{\"name\":[\"[TutsNode.net] - Blender Masterclass Learn 3D Modeling from AZ\\\\/6 - Advanced Animation Simulation\\\\/63 - Cloth Simulation.mp4\"],\"size\":[335012137]}," +
                "{\"name\":[\"TutsNode.net.txt\"],\"size\":[63]}]";
        Method m = MagnetMatcher.class.getDeclaredMethod("parseApibayFilesJson", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<Object> files = (List<Object>) m.invoke(null, sample);
        assertEquals(2, files.size());
        Field pathF = files.get(0).getClass().getField("path");
        Field sizeF = files.get(0).getClass().getField("size");
        long targetSize = 335012137L;
        int exactCount = 0;
        String matchedPath = "";
        for (Object f : files) {
            long sz = sizeF.getLong(f);
            if (sz == targetSize) { exactCount++; matchedPath = (String) pathF.get(f); }
        }
        assertEquals(1, exactCount);
        assertTrue(matchedPath.endsWith("63 - Cloth Simulation.mp4"));
        assertTrue(MagnetMatcher.buildQueries("63 - Cloth Simulation.mp4").size() >= 1);
    }

    @Test
    public void testDmhyXmlExactLengthMatching() throws Exception {
        String xml = "<?xml version=\"1.0\"?><rss><channel><item><title>Lesson 01</title>" +
                "<enclosure url=\"magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567\" length=\"123456\" type=\"application/x-bittorrent\"/>" +
                "</item><item><title>Wrong Size</title>" +
                "<enclosure url=\"magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\" length=\"999\"/>" +
                "</item></channel></rss>";
        Method m = MagnetMatcher.class.getDeclaredMethod("parseDmhyXml", String.class, String.class, long.class, MagnetMatcher.Options.class);
        m.setAccessible(true);
        MagnetMatcher.Options opt = new MagnetMatcher.Options();
        opt.includeNonExact = false;
        @SuppressWarnings("unchecked")
        List<Candidate> list = (List<Candidate>) m.invoke(null, xml, "Lesson 01.mp4", 123456L, opt);
        assertEquals(1, list.size());
        assertTrue(list.get(0).exactSize);
    }
}
