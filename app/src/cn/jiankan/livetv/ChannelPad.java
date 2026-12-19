package cn.jiankan.livetv;

/** 1 2 3 / 4 5 6 / 7 8 9 / Delete 0 Watch. Only Watch commits a tune. */
final class ChannelPad {
    static final int DELETE = 9, WATCH = 11;
    private final Channels channels;
    private boolean active;
    private int focus;
    private String digits = "", error = "";

    ChannelPad(Channels channels) { this.channels = channels; }

    void open() {
        close();
        active = true;
    }
    void close() {
        active = false;
        focus = 0;
        digits = error = "";
    }
    boolean active() { return active; }
    int focus() { return focus; }
    String digits() { return digits; }
    String error() { return error; }
    int target() {
        if (digits.isEmpty()) return -1;
        return channels.indexOfNumber(Integer.parseInt(digits));
    }
    void move(int dx, int dy) {
        if (!active) return;
        int row = Channels.wrap(focus/3 + dy,4);
        int column = Channels.wrap(focus%3 + dx,3);
        focus = row*3 + column;
    }
    int digit(int number) {
        if (number < 0 || number > 9) return -1;
        return press(number == 0 ? 10 : number-1);
    }
    int press() { return press(focus); }
    int press(int cell) {
        if (!active || cell < 0 || cell > WATCH) return -1;
        focus = cell;
        error = "";
        if (cell == DELETE) {
            if (!digits.isEmpty()) digits = digits.substring(0,digits.length()-1);
        } else if (cell == WATCH) {
            int index = target();
            if (index >= 0) return index;
            if (digits.isEmpty() || digits.equals("0")) {
                error = digits.isEmpty() ? "请先输入台号" : "请再输入一位";
                focus = 0;
            } else invalidNumber();
        } else if (digits.length() == 2) {
            error = "请先删除一位";
            focus = DELETE;
        } else {
            digits += cell == 10 ? 0 : cell+1;
            // Take as long as needed between digits. Even a complete number
            // only moves the highlight, never changes the programme itself.
            if (digits.length() == 2) {
                if (target() >= 0) focus = WATCH;
                else invalidNumber();
            }
        }
        return -1;
    }
    private void invalidNumber() {
        error = channels.invalidNumber(Integer.parseInt(digits));
        focus = DELETE;
    }
}
