package cn.jiankan.livetv;

import java.util.ArrayList;
import java.util.List;

/** The recent list is separate from the permanent channel numbers and groups. */
final class ChannelMenu {
    static final int ROWS = 6;
    private final Channels channels;
    private final List<Integer> history = new ArrayList<>();
    private final List<Integer> snapshot = new ArrayList<>();
    private int recentRow = -1;

    ChannelMenu(Channels channels, String saved, int last) {
        this.channels = channels;
        for (String field : saved.split(",")) {
            try {
                int i = channels.indexOfNumber(Integer.parseInt(field)+1);
                if (valid(i) && !history.contains(i)) history.add(i);
                if (history.size() == ROWS) break;
            } catch (NumberFormatException ignored) {}
        }
        int index = channels.indexOfNumber(last+1);
        if (valid(index)) remember(index);
    }

    private boolean valid(int index) { return index >= 0 && index < channels.count(); }
    int last() { return history.isEmpty() ? -1 : history.get(0); }
    int returnTo() { return last() == channels.current ? -1 : last(); }
    int previous() {
        for (int index : history) if (index != channels.current) return index;
        return -1;
    }

    // On a slow restore there is no pending switch to cancel. Offer the
    // most recently watched native station, without changing the history.
    int slowReturn() {
        if (last() != channels.current || channels.at(channels.current).directUrl != null)
            return returnTo();
        for (int index : history) if (channels.at(index).directUrl != null) return index;
        return channels.at(0).directUrl != null ? 0 : -1;
    }

    // Called only after a real picture. Neither browsing nor failed tunes count.
    String remember(int index) {
        history.remove(Integer.valueOf(index));
        history.add(0,index);
        if (history.size() > ROWS) history.remove(ROWS);
        StringBuilder result = new StringBuilder();
        for (int item : history) {
            if (result.length() != 0) result.append(',');
            result.append(channels.at(item).savedId());
        }
        return result.toString();
    }

    void open(boolean recent) {
        channels.select(channels.current);
        // Don't move the focus if a pending tune completes with the guide open.
        snapshot.clear();
        snapshot.addAll(history);
        recentRow = -1;
        if (recent) show(-1);
    }
    boolean hasRecent() { return !snapshot.isEmpty(); }
    int tab() { return recentRow >= 0 ? -1 : channels.group(); }
    void show(int group) {
        if (group < 0 && hasRecent()) {
            if (recentRow < 0)
                recentRow = snapshot.size()>1 && snapshot.get(0)==channels.current ? 1 : 0;
        } else {
            recentRow = -1;
            channels.showGroup(group);
        }
    }
    void move(int delta) {
        if (recentRow >= 0) recentRow = Channels.wrap(recentRow+delta,snapshot.size());
        else channels.browse(delta);
    }
    int focus() { return recentRow >= 0 ? snapshot.get(recentRow) : channels.cursor; }
    int size() { return recentRow >= 0 ? snapshot.size() : channels.limit()-channels.first(); }
    int firstRow() { return recentRow >= 0 ? 0 : channels.top(ROWS)-channels.first(); }
    int item(int row) {
        int pos = firstRow()+row;
        if (row < 0 || row >= ROWS || pos >= size()) return -1;
        return recentRow >= 0 ? snapshot.get(pos) : channels.first()+pos;
    }
}
