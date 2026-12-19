package cn.jiankan.livetv;

public class TvPageTest {
    private static void check(String expected, String input) {
        if (!expected.equals(TvPage.trim(input))) throw new AssertionError("Unexpected TV hints in " + input);
    }
    private static void tvHints() {
        String head = "<head><meta charset=utf-8>";
        String scripts = "<script src=https://s.yangshipin.cn/site.js></script><script>init()</script>";
        String css = "<link href=/css/chunk-1ea03fe6.01f80de8.css rel=prefetch>";
        String js = "<link href=/js/chunk-1ea03fe6.4dff15d2.js rel=prefetch>";
        String other = "<link href=/css/chunk-07626941.58d8209b.css rel=prefetch>";
        String end = "<link href=/js/app.40ff9730.js rel=preload as=script></head><body></body>";
        String expected = head + "<link href=/css/chunk-1ea03fe6.01f80de8.css rel=preload as=style>"
            + "<link href=/js/chunk-1ea03fe6.4dff15d2.js rel=preload as=script>" + scripts + end;
        String original = head + scripts + other + css + js + end;
        check(expected,original);
        check(expected,expected);
        check(expected.replace("4dff15d2","1234abef"),original.replace("4dff15d2","1234abef"));
        String baseline = head + scripts + end;
        check(baseline,head + scripts + js + end);
        check(baseline,head + scripts + css + js + js + end);
        check(baseline,original.replace("4dff15d2","xyz"));
        check(baseline,original.replace("1ea03fe6","aabbccdd"));
        String external = js.replace("/js/","//other.example/js/");
        check(head + scripts + external + end,head + scripts + css + external + end);
        String base = "<BASE href=https://other.example/>";
        check(head + base + scripts + end,head + base + scripts + css + js + end);
        check(head + scripts + "<!---->" + end,head + scripts + "<!--" + css + js + "-->" + end);
    }
    public static void main(String[] args) {
        tvHints();
        String styles = "<link href=/css/chunk-23d2.3a09.css rel=prefetch>";
        String lazy = "<link href=/js/chunk-2fb3.53a4.js rel=prefetch>";
        String needed = "<link href=/js/chunk-vendors.86ef4b5a.js rel=preload as=script>"
            + "<script src=/js/chunk-2fb3.53a4.js></script>"
            + "<link href=/other/path rel=prefetch><link rel=stylesheet href=/css/main.css>";
        String actual = TvPage.trim(styles + needed + lazy);
        if (!actual.equals(needed)) throw new AssertionError("Keep scripts, styles and preloads");
        for (String url : new String[]{"https://www.yangshipin.cn/tv/home?pid=1&extra=2",
                "https://www.yangshipin.cn/tv/home?pid=1#frame","http://www.yangshipin.cn/tv/home?pid=1",
                "https://www.yangshipin.cn.example.org/tv/home?pid=1",
                "https://www.yangshipin.cn/tv/playlist.m3u8"}) {
            if (TvPage.begin(url,"test") != null) throw new AssertionError("Unexpected request "+url);
        }
        System.out.println("Passed TV page startup filtering and URL checks.");
    }
}
