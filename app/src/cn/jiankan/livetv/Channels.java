package cn.jiankan.livetv;

import java.io.*;
import java.util.*;
import java.util.regex.Pattern;

final class Channels {
    static final class Station {
        private static final Pattern DIRECT = Pattern.compile(
            "https://shangyan-livod-cdn\\.cmsrict\\.com/gitv_live/(G_[A-Z0-9]+(?:-[A-Z0-9]+)*)/\\1\\.m3u8");
        final int no;
        final String name, detail;
        final String[] pages;
        final String directUrl;
        Station(int no, String[] parts) {
            if (parts.length < 3) throw new IllegalArgumentException("Channel missing an address");
            this.no = no;
            name = parts[0];
            detail = parts[1];
            // Keep saved web player indices stable when adding a native stream.
            String last = parts[parts.length-1];
            directUrl = DIRECT.matcher(last).matches() ? last : null;
            pages = Arrays.copyOfRange(parts, 2, directUrl == null ? parts.length : parts.length-1);
            if (pages.length == 0) throw new IllegalArgumentException("Channel missing a web player");
            for (String url: pages) {
                String lower = url.toLowerCase(Locale.ROOT);
                if (!url.startsWith("https://") || lower.contains(".m3u8") || lower.contains("cmsrict.com"))
                    throw new IllegalArgumentException("Invalid web player address for channel "+no);
            }
        }
        String number() { return (no < 10 ? "0" : "") + no; }
        // Existing installations use the original zero-based channel number
        // for last, recent and page preferences. Never persist a row index.
        int savedId() { return no - 1; }
        String label() { return name + (detail.isEmpty() ? "" : "  " + detail); }
        boolean isHdPage(int page) {
            return no == 1 && pages[page].startsWith("https://www.yangshipin.cn/tv/home?");
        }
        int preferredPage(int previous, boolean coolingDown) {
            if (no == 1 && !coolingDown) {
                for (int i=0; i<pages.length; i++) if (isHdPage(i)) return i;
            }
            return wrap(previous,pages.length);
        }
    }
    private final List<Station> items = new ArrayList<>();
    private final int[] starts, saved;
    int current, cursor;
    Channels(InputStream data, int savedId) throws IOException {
        int satellite = -1, hunan = -1, nextNumber = 1;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(data,"UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                if (line.equals("[skip="+nextNumber+"]")) {
                    nextNumber++;
                    continue;
                }
                if (line.equals("[satellite]")) {
                    if (satellite >= 0 || items.isEmpty()) throw new IOException("Invalid satellite group");
                    satellite = items.size();
                    continue;
                }
                if (line.equals("[hunan]")) {
                    if (hunan >= 0 || satellite < 0 || items.size() <= satellite)
                        throw new IOException("Invalid Hunan group");
                    hunan = items.size();
                    continue;
                }
                if (line.startsWith("[") || nextNumber > 99) throw new IOException("Invalid channel number or section");
                items.add(new Station(nextNumber++, line.split("\\t")));
            }
        }
        if (satellite < 0 || satellite >= items.size()) throw new IOException("Invalid channel groups");
        starts = hunan >= 0 && hunan < items.size()
            ? new int[] {0, satellite, hunan} : new int[] {0, satellite};
        saved = starts.clone();
        select(Math.max(0, indexOfNumber(savedId+1)));
    }
    int count() { return items.size(); }
    Station at(int index) { return items.get(index); }
    int indexOfNumber(int number) {
        for (int i=0; i<items.size(); i++) if (at(i).no == number) return i;
        return -1;
    }
    String invalidNumber(int number) {
        int last = at(count()-1).no;
        return number > 0 && number <= last ? "没有 " + number + " 台" : "请输入 1 到 " + last;
    }
    int groups() { return starts.length; }
    int group() {
        int g = groups()-1;
        while (cursor < starts[g]) g--;
        return g;
    }
    int first() { return starts[group()]; }
    int limit() {
        int next = group()+1;
        return next < groups() ? starts[next] : count();
    }
    static int wrap(int i, int n) { return (i%n+n)%n; }
    int stepped(int delta) { return wrap(current+delta,count()); }
    void select(int i) {
        current = cursor = i;
        saved[group()] = i;
    }
    void browse(int delta) {
        cursor = first() + wrap(cursor - first() + delta, limit() - first());
        saved[group()] = cursor;
    }
    void showGroup(int number) { cursor = saved[Math.max(0,Math.min(groups()-1,number))]; }
    int top(int rows) { return Math.max(first(),Math.min(cursor-(rows-1)/2,limit()-rows)); }
}
