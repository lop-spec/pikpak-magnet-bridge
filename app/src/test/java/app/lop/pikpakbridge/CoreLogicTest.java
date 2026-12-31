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

    @Test
    public void testDevalueAndFolderChildren() throws Exception {
        java.util.List<Object> raw = new java.util.ArrayList<>();
        raw.add(new JSONArray());
        raw.add(new JSONArray()); // 0 placeholder
        raw.add(new JSONObject()); // 1
        raw.add(new JSONObject()); // 2
        raw.add(new JSONObject()); // 3
        raw.add("OK"); // 4
        raw.add("drive#folder"); // 5
        raw.add("ROOT_ID"); // 6
        raw.add("RootDir"); // 7
        raw.add(""); // 8
        raw.add(""); // 9 hash
        raw.add(""); // 10 ext
        raw.add("drive#file"); // 11
        raw.add("VID_ID"); // 12
        raw.add("lesson01.mp4"); // 13
        raw.add("123456"); // 14
        raw.add("mkv"); // not used

        JSONObject rootObj = new JSONObject().put("data", 2);
        JSONObject dataObj = new JSONObject().put("$rootMeta", 3).put("$children", 4);
        JSONObject rootMeta = new JSONObject().put("title", 7).put("share_status", 4).put("files", new JSONArray().put(5));
        JSONObject childList = new JSONObject().put("files", new JSONArray().put(6));
        JSONObject rootFolderItem = new JSONObject().put("kind", 5).put("id", 6).put("name", 7).put("parent_id", 8).put("size", 9).put("hash", 9).put("file_extension", 10);
        JSONObject childItem = new JSONObject().put("kind", 11).put("id", 12).put("name", 13).put("parent_id", 6).put("size", 14).put("hash", 9).put("file_extension", 10);

        raw.set(0, new JSONArray().put(1));
        raw.set(1, rootObj);
        raw.set(2, dataObj);
        raw.set(3, rootMeta);
        raw.set(4, childList);
        raw.set(5, rootFolderItem);
        raw.set(6, childItem);

        JSONArray table = new JSONArray();
        for (Object o : raw) table.put(o);

        Devalue dv = new Devalue(table);
        Map<String, Object> rootMap = Devalue.asMap(dv.resolveRoot());
        assertNotNull(rootMap);
        Map<String, Object> dataMap = Devalue.asMap(rootMap.get("data"));
        assertNotNull(dataMap);
        List<Object> fs = Devalue.asList(Devalue.asMap(dataMap.get("$children")).get("files"));
        assertEquals(1, fs.size());
        PFile childP = new PFile("x", "y", 1, "drive#file", "", "", "");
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
