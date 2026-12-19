package cn.jiankan.livetv;

public class TvPageTest {
    public static void main(String[] args) {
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
