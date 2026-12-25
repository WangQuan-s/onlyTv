package cn.jiankan.livetv;

public final class WebFallbackTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        WebFallback routes = new WebFallback();
        check(!routes.active(0), "Cold start always prefers direct");
        routes.connectionFailed(2,100);
        routes.connectionFailed(2,500);
        check(!routes.active(500), "One failing station is not a widespread failure");
        routes.connectionFailed(3,60501);
        check(!routes.active(60501), "Do not combine failures over a minute apart");
        routes.connectionFailed(4,120501);
        check(routes.active(120501), "Two stations within one minute qualify");
        routes.connectionFailed(5,150500);
        check(routes.active(150500) && !routes.active(150501), "No rolling extension");
        routes.connectionFailed(6,150502);
        check(!routes.active(150502), "Do not carry a sample across an expired window");
        routes.clear();
        routes.connectionFailed(7,150503);
        check(!routes.active(150503), "A recovery forgets a single sample");
        routes.connectionFailed(8,150504);
        check(routes.active(150504), "An independent outage can be recognized");
        routes.clear();
        check(!routes.active(150505), "A recovery ends the current window");
        System.out.println("Passed direct service failure, expiry and recovery checks.");
    }
}
