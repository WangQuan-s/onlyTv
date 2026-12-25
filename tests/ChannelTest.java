package cn.jiankan.livetv;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class ChannelTest {
    private static void check(boolean result, String description) {
        if (!result) throw new AssertionError(description);
    }
    private static Channels open(int position) throws Exception {
        return new Channels(new FileInputStream("app/assets/channels.tsv"),position);
    }
    private static String stream(String id) {
        return "https://shangyan-livod-cdn.cmsrict.com/gitv_live/"+id+"/"+id+".m3u8";
    }
    private static void reject(String... fields) {
        try {
            new Channels.Station(1,fields);
            throw new AssertionError("Unexpected stream accepted");
        } catch (IllegalArgumentException expected) {}
    }
    private static void testStreams(Channels c) {
        String[] satellite = {
            "BEIJING-HQ","DONGFANG-HQ","HUNAN-HQ","ZHEJIANG-HQ","JIANGSU-HQ","SHANDONG-HQ",
            "ANHUI-HQ","GUANGDONG-HQ","SHENZHEN-HQ","HENAN-HQ","HEBEI-HQ","HUBEI-HQ",
            "TIANJIN-HQ","LIAONING-HQ","HEILONGJIANG-HQ","JILIN-HQ","DONGNAN-HQ","JIANGXI-HQ",
            "SICHUAN-HQ","CHONGQING-HQ","GUANGXI-HQ","YUNNAN-HQ","GUIZHOU-HQ","HAINAN-HQ",
            null,"GANSU-HQ","XINJIANG","NEIMENGGU","QINGHAI","SHANXI-HQ"
        };
        int count=0;
        for (int i=0; i<c.count(); i++) {
            Channels.Station s=c.at(i);
            int no=s.no;
            String id=null;
            if (no<=17) id="G_CCTV-"+no+"-HQ";
            if (no==18) id="G_CCTV-5PLUS";
            if (no>=19 && no<=48 && satellite[no-19]!=null) id="G_"+satellite[no-19];
            if (id==null) check(s.directUrl==null,"Web-only channel "+no);
            else {
                check(stream(id).equals(s.directUrl),"Native route for channel "+no);
                count++;
            }
            boolean two=no<=18 || Arrays.asList(19,20,22,23,24,27,28,29,30,33,36,39,40,41).contains(no);
            check(s.pages.length==(two?2:1),"Web fallback count for channel "+no);
            for (String url:s.pages) check(!url.contains(".m3u8"),"HLS mixed with web players");
        }
        check(count==46,"Native stream count");
        check(c.at(41).name.equals("山西卫视") && c.at(46).name.equals("陕西卫视"),"Shanxi/Shaanxi mapping");
        String web="https://example.com/tv", alt="https://example.com/backup", hls=stream("G_CCTV-1-HQ");
        Channels.Station with=new Channels.Station(1,new String[]{"test","",web,alt,hls});
        check(Arrays.equals(with.pages,new String[]{web,alt}),"Web fallback order");
        reject("test","",hls);
        reject("test","",web,hls,alt);
        reject("test","",web,hls.replace("https:","http:"));
        reject("test","",web,hls.replace("cmsrict.com","cmsrict.com.example.org"));
        reject("test","",web,hls.replace("1-HQ.m3u8","2-HQ.m3u8"));
        reject("test","",web,hls+"?invalid");
        reject("test","",web,hls.replace(".m3u8",".html"));
    }
    private static void testLocalGroup(int size) throws Exception {
        StringBuilder input=new StringBuilder("中央台\t\thttps://example.com/1\n[satellite]\n卫视\t\thttps://example.com/2\n");
        if (size>=0) input.append("[hunan]\n");
        for (int i=0;i<size;i++) input.append("湖南").append(i).append("\t\thttps://example.com/local/").append(i).append('\n');
        Channels c=new Channels(new ByteArrayInputStream(input.toString().getBytes(StandardCharsets.UTF_8)),0);
        check(c.groups()==(size>0 ? 3 : 2),"Group count with optional local block");
        c.showGroup(-1);
        check(c.cursor==0,"Clamp left edge");
        c.showGroup(1);
        check(c.first()==1 && c.limit()==2 && c.cursor==1,"Satellite group bounds");
        c.showGroup(2);
        check(c.group()==c.groups()-1 && c.cursor==c.first(),"Enter last group");
        c.showGroup(3);
        check(c.group()==c.groups()-1,"Clamp right edge");
        c.browse(-1);
        check(c.cursor==c.count()-1 && c.top(6)==c.first(),"Short group backward wrap");
        c.showGroup(0);
        c.showGroup(2);
        check(c.cursor==c.count()-1 && c.current==0,"Remember local group cursor without tuning");
        c.browse(1);
        check(c.cursor==c.first(),"Short group forward wrap");
        c.select(c.count()-1);
        check(c.stepped(1)==0,"Last local station wraps to first central station");
    }
    private static void remoteNavigation() throws Exception {
        Channels lineup = open(14);
        ChannelMenu menu = new ChannelMenu(lineup,"14,1,2",14);
        menu.open(false);
        menu.move(1);
        check(lineup.at(menu.focus()).no==17,"CH+ skips the retired channel");
        menu.move(-1);
        check(lineup.at(menu.focus()).no==15,"CH- returns to the preceding channel");
        menu.show(1);
        menu.page(1);
        check(lineup.at(menu.focus()).no==25,"Page Down advances six rows in a long list");
        menu.page(-1);
        check(lineup.at(menu.focus()).no==19,"Page Up reverses Page Down");
        menu.show(2);
        menu.page(-1);
        check(lineup.at(menu.focus()).no==54,"Page Up wraps on a six-row list");
        menu.page(1);
        check(lineup.at(menu.focus()).no==49,"Page Down wraps on a six-row list");
        menu.open(true);
        menu.page(1);
        check(menu.focus()==menu.item(2),"Page Down moves one row in three recents");
        menu.page(-1);
        check(menu.focus()==menu.item(1),"Page Up moves back in recents");
        check(lineup.current==14 && menu.last()==14,"Remote browsing leaves playback and history alone");
    }
    private static void recentChannels() throws Exception {
        Channels lineup = open(0);
        ChannelMenu menu = new ChannelMenu(lineup,"",-1);
        menu.open(true);
        check(!menu.hasRecent() && menu.tab()==0 && menu.focus()==0,"No empty tab at first launch");
        check(menu.previous()==-1,"No return hint without a real past station");
        check(menu.remember(0).equals("0"),"First successful playback");
        check(menu.previous()==-1,"Do not offer to return to the current station");
        lineup.select(15);
        check(menu.returnTo()==0,"Cancel a pending station");
        menu.open(false);
        menu.show(1);
        menu.move(2);
        check(menu.focus()==19 && menu.last()==0,"Browsing alone never changes history");
        lineup.select(19);
        String saved = menu.remember(19);
        check(saved.equals("20,0") && menu.returnTo()==-1,"Success changes return station");
        check(menu.slowReturn()==0,"A slow restore can return from a native channel's web fallback");
        Channels two = open(1);
        ChannelMenu slow = new ChannelMenu(two,"1,20,0",1);
        check(slow.returnTo()==-1 && two.at(slow.slowReturn()).no==21,
                "Slow restore of 02 offers 21, not 02 itself");
        check(slow.last()==two.current,"The escape route never changes history");
        check(new ChannelMenu(open(0),"0",0).slowReturn()==-1,"Never offer a loop back to 01");
        check(new ChannelMenu(open(0),"0,48",0).slowReturn()==47,"01 can return to a watched web channel");
        lineup.select(41);
        ChannelMenu restored = new ChannelMenu(lineup,"42,15,48,20,0",42);
        check(restored.returnTo()==-1 && restored.slowReturn()==19,"Offer the most recent native channel");
        check(restored.last()==41,"Offering a station must not change the saved station");
        check(new ChannelMenu(lineup,"42,48",42).slowReturn()==0,"Default to CCTV-1 when only web stations were watched");
        lineup.select(19);
        check(restored.slowReturn()==41,"A normal channel change still returns to its origin");
        menu = new ChannelMenu(lineup,saved+",no,99,-1,20",20);
        menu.open(true);
        check(menu.tab()==-1 && menu.focus()==0 && menu.size()==2 && menu.previous()==menu.focus(),
              "Left and confirm follows the same previous station as the Back hint");
        menu.move(1);
        check(menu.focus()==19 && menu.item(1)==0 && menu.item(2)==-1,"Wrap short list");
        menu.show(0);
        menu.show(1);
        menu.show(2);
        check(menu.focus()==47,"Hunan tab remains accessible");
        for (int n=1;n<=8;n++) menu.remember(n);
        check(menu.remember(7).equals("7,8,6,5,4,3"),"Recents deduplicate and stay bounded");
        menu.open(true);
        int focus=menu.focus();
        menu.remember(19);
        check(menu.focus()==focus && menu.item(0)==7,"Recovery cannot move focus under OK");
        menu.open(true);
        check(menu.item(0)==19 && menu.focus()==7,"Refresh on next open");
        menu.show(0);
        for (int n=0;n<lineup.count();n++) {
            lineup.select(n);
            menu.open(false);
            check(menu.item(n-lineup.top(6))==n,"Row mapping for "+n);
            menu.show(20);
            check(menu.tab()==2,"Clamp at Hunan");
        }
    }
    private static void removedChannel() throws Exception {
        Channels c=open(15);
        check(c.current==0 && c.indexOfNumber(16)==-1,"Retired saved station opens CCTV-1");
        ChannelMenu menu=new ChannelMenu(c,"15,20,15,53,14",15);
        menu.open(true);
        check(menu.size()==3 && c.at(menu.item(0)).no==21 && c.at(menu.item(1)).no==54
                && c.at(menu.item(2)).no==15,"Drop retired id, keep original history order");
        check(menu.remember(c.indexOfNumber(17)).equals("16,20,53,14"),"Save stable ids across gaps");
        for (int no=1;no<=54;no++) if (no!=16) {
            Channels restored=open(no-1);
            check(restored.at(restored.current).no==no && restored.at(restored.current).savedId()==no-1,
                    "Preserve last channel and web route key "+no);
        }
        c.select(c.indexOfNumber(15));
        check(c.at(c.stepped(1)).no==17,"Down skips missing number");
        c.browse(1);
        check(c.at(c.cursor).no==17,"No empty row in guide");
        c.select(c.cursor);
        check(c.at(c.stepped(-1)).no==15,"Up skips missing number");
    }
    public static void main(String[] args) throws Exception {
        removedChannel();
        remoteNavigation();
        recentChannels();
        for (int size=-1;size<=6;size++) testLocalGroup(size);
        Channels c=open(-1);
        check(c.current==0 && open(500).current==0,"Invalid saved position");
        check(c.limit()==17 && c.count()==53,"Incomplete lineup");
        testStreams(c);
        String[] local={"湖南电影","湖南电视剧","湖南经视","湖南都市","湖南娱乐","金鹰卡通"};
        for (int i=0; i<local.length; i++)
            check(c.at(i+47).name.equals(local[i]),"Unexpected Hunan channel "+(i+49));
        c.showGroup(1);
        c.showGroup(2);
        check(c.cursor==47 && c.group()==2,"D-pad reaches Hunan from CCTV");
        c.browse(-1);
        check(c.cursor==52 && c.top(6)==47,"Six channels fit on the screen");
        c.showGroup(0);
        check(c.groups()==(c.count()>47 ? 3 : 2),"Wrong group count");
        check(c.at(17).name.equals("北京卫视") && c.at(19).name.equals("湖南卫视") &&
              c.at(46).name.equals("陕西卫视"),"Existing satellite station numbers moved");
        check(c.at(0).label().equals("央视一套  综合"),"Unexpected first channel");
        check(c.at(0).preferredPage(1,false)==0 && c.at(0).isHdPage(0)
              && c.at(0).pages[0].endsWith("pid=600001859"),"Try HD automatically after upgrade");
        check(c.at(0).preferredPage(1,true)==1 && !c.at(0).isHdPage(1)
              && c.at(0).pages[1].equals("https://tv.cctv.com/live/cctv1/m/index.shtml"),
              "HD failure temporarily remembers the working CCTV player");
        for(int i=1;i<c.count();i++)
            for(int p=0;p<c.at(i).pages.length;p++)
                check(c.at(i).preferredPage(p,false)==p
                    && !c.at(i).isHdPage(p),"Preserve other station preferences");
        check(c.at(12).detail.equals("新闻") && c.at(16).name.equals("央视5+"),"CCTV mapping");
        check(c.stepped(-1)==c.count()-1,"Wrap backwards");
        Set<String> pages=new HashSet<>(), names=new HashSet<>();
        for(int i=0;i<c.count();i++) {
            c.select(i);
            check(c.current==i&&c.cursor==i&&c.at(i).no==(i<15 ? i+1 : i+2),"Station numbering");
            check(c.at(i).number().length()==2,"Numeric input length");
            check(c.stepped(+1)==(i+1)%c.count(),"Wrap forwards");
            check(c.group()==(i<17?0:i<47?1:2),"Group");
            check(names.add(c.at(i).name),"Duplicate name");
            for(String url:c.at(i).pages) check(url.startsWith("https://")&&pages.add(url),"Duplicate page or invalid URL");
            int group=c.group();
            c.showGroup((group+1)%c.groups());
            check(c.group()!=group,"Switch group");
            c.showGroup(group);
            check(c.cursor==i,"Remember focus");
            for(int delta:new int[]{-6,-1,1,6}) {
                c.browse(delta);
                check(c.cursor>=c.top(6) && c.cursor<c.top(6)+6,"Focus visible");
                check(c.group()==group && c.current==i,"Preview changed playback");
                c.browse(-delta);
                check(c.cursor==i,"Undo browse");
            }
        }
        check(pages.size()==84,"Preserve all web fallback pages");
        System.out.println("Passed navigation and route tests for "+c.count()+" channels, 46 streams and "+pages.size()+" pages.");
    }
}
