package cn.jiankan.livetv;

public class ChannelPadTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void navigation(ChannelPad pad) {
        pad.open();
        check(pad.active() && pad.focus()==0 && pad.target()==-1,"Open on 1 without entering it");
        pad.move(-1,0);
        check(pad.focus()==2,"Left from 1 reaches 3");
        pad.move(0,-1);
        check(pad.focus()==ChannelPad.WATCH,"Up from 3 reaches Watch");
        pad.move(1,0);
        check(pad.focus()==ChannelPad.DELETE,"Right from Watch reaches Delete");
        pad.move(0,1);
        check(pad.focus()==0 && pad.digits().isEmpty(),"Down from Delete returns to 1");
        check(pad.press()==-1 && pad.digits().equals("1"),"Select a single digit");
        for (int i=0; i<120; i++) pad.move(1,1);
        check(pad.focus()==0 && pad.target()==0,"Keep a partial number during navigation");
        pad.move(0,1);
        check(pad.press()==-1 && pad.digits().equals("14"),"Second digit only previews");
        check(pad.press()==13,"Confirm 14 with a separate press");
        pad.close();
        pad.move(1,1);
        check(!pad.active() && pad.digit(1)==-1 && pad.press(ChannelPad.WATCH)==-1 &&
              pad.digits().isEmpty() && pad.error().isEmpty(),"No input while closed");
    }

    private static void allNumbers(ChannelPad pad) {
        for (int i=1; i<=9; i++) {
            pad.open();
            check(pad.press(i-1)==-1 && pad.target()==i-1 && pad.focus()==i-1,"Single digit "+i);
            check(pad.press(ChannelPad.WATCH)==i-1,"Confirm single digit "+i);
        }
        for (int i=0; i<100; i++) {
            pad.open();
            check(pad.digit(i/10)==-1 && pad.error().isEmpty(),"Accept first digit of "+i);
            check(pad.digit(i%10)==-1 && pad.digits().equals((i<10 ? "0" : "")+i),"Hold two digits "+i);
            if (i>=1 && i<=54 && i!=16) {
                int expected = i<16 ? i-1 : i-2;
                check(pad.target()==expected && pad.error().isEmpty(),"Preview "+i);
                check(pad.focus()==ChannelPad.WATCH && pad.press()==expected,"Confirm "+i);
            } else {
                check(pad.target()==-1 && !pad.error().isEmpty(),"Reject "+i);
                check(pad.focus()==ChannelPad.DELETE && pad.press(ChannelPad.WATCH)==-1,"No tune for "+i);
                check(pad.press()==-1 && pad.digits().length()==1 && pad.error().isEmpty(),"Correct "+i);
            }
        }
    }

    private static void corrections(ChannelPad pad) {
        pad.open();
        check(pad.press(ChannelPad.WATCH)==-1 && !pad.error().isEmpty(),"Empty Watch");
        check(pad.press(ChannelPad.DELETE)==-1 && pad.digits().isEmpty(),"Delete while empty");
        check(pad.press(10)==-1 && pad.digits().equals("0") && pad.error().isEmpty(),"Leading zero");
        check(pad.press(ChannelPad.WATCH)==-1 && pad.digits().equals("0"),"Zero alone cannot tune");
        check(pad.press(8)==-1 && pad.target()==8 && pad.error().isEmpty(),"Correct to 09");
        check(pad.digit(7)==-1 && pad.digits().equals("09") && !pad.error().isEmpty(),"Keep both digits");
        check(pad.press()==-1 && pad.digits().equals("0"),"Delete last digit only");
        check(pad.press()==-1 && pad.digits().isEmpty(),"Delete leading zero");
        pad.digit(5);
        pad.digit(5);
        pad.open();
        check(pad.focus()==0 && pad.target()==-1 && pad.error().isEmpty(),"Reopen clears invalid input");
        check(pad.press(-1)==-1 && pad.press(12)==-1 && pad.digit(-1)==-1 &&
              pad.digit(10)==-1 && pad.digits().isEmpty(),"Ignore out-of-range input");
        pad.open();
        pad.digit(1);
        pad.digit(6);
        check(pad.target()==-1 && pad.error().contains("16"),"Show the missing number");
        check(pad.press()==-1 && pad.digits().equals("1"),"Delete only 6");
        check(pad.digit(7)==-1 && pad.press()==15,"Correct 16 to 17 before confirming");
    }

    public static void main(String[] args) throws Exception {
        ChannelPad pad = new ChannelPad(new Channels(new java.io.FileInputStream("app/assets/channels.tsv"),0));
        navigation(pad);
        allNumbers(pad);
        corrections(pad);
        System.out.println("Passed keypad navigation, confirmation and correction tests for 00 through 99.");
    }
}
