package cn.jiankan.livetv;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

public class ChannelTest {
    private static void check(boolean result, String description) {
        if (!result) throw new AssertionError(description);
    }
    private static Channels open(int position) throws Exception {
        return new Channels(new FileInputStream("app/assets/channels.tsv"),position);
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
    public static void main(String[] args) throws Exception {
        for (int size=-1;size<=6;size++) testLocalGroup(size);
        Channels c=open(-1);
        check(c.current==0 && open(500).current==0,"Invalid saved position");
        check(c.limit()==18 && c.count()==54,"Incomplete lineup");
        String[] local={"湖南电影","湖南电视剧","湖南经视","湖南都市","湖南娱乐","金鹰卡通"};
        for (int i=0; i<local.length; i++)
            check(c.at(i+48).name.equals(local[i]),"Unexpected Hunan channel "+(i+49));
        c.showGroup(1);
        c.showGroup(2);
        check(c.cursor==48 && c.group()==2,"D-pad reaches Hunan from CCTV");
        c.browse(-1);
        check(c.cursor==53 && c.top(6)==48,"Six channels fit on the screen");
        c.showGroup(0);
        check(c.groups()==(c.count()>48 ? 3 : 2),"Wrong group count");
        check(c.at(18).name.equals("北京卫视") && c.at(20).name.equals("湖南卫视") &&
              c.at(47).name.equals("陕西卫视"),"Existing satellite station numbers moved");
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
        check(c.at(12).detail.equals("新闻") && c.at(17).name.equals("央视5+"),"CCTV mapping");
        check(c.stepped(-1)==c.count()-1,"Wrap backwards");
        Set<String> pages=new HashSet<>(), names=new HashSet<>();
        for(int i=0;i<c.count();i++) {
            c.select(i);
            check(c.current==i&&c.cursor==i&&c.at(i).no==i+1,"Station numbering");
            check(c.at(i).number().length()==2,"Numeric input length");
            check(c.stepped(+1)==(i+1)%c.count(),"Wrap forwards");
            check(c.group()==(i<18?0:i<48?1:2),"Group");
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
        System.out.println("Passed navigation tests for "+c.count()+" channels with "+pages.size()+" pages.");
    }
}
