package br.com.rac.print;
import java.util.TreeSet;
/** One-based input, zero-based output. No duplicate pages. */
final class PageSelection {
    static int[] parse(String input,int count) {
        if(count<1) throw new IllegalArgumentException("PDF sem páginas.");
        String q=input==null?"":input.trim();
        if(q.isEmpty()||q.equalsIgnoreCase("todas")) {
            int[] all=new int[count]; for(int i=0;i<count;i++)all[i]=i; return all;
        }
        TreeSet<Integer> selected=new TreeSet<>();
        for(String part:q.split(",",-1)){
            String[] bounds=part.trim().split("-",-1);
            if(bounds.length>2||!bounds[0].trim().matches("[0-9]{1,9}")||
               (bounds.length==2&&!bounds[1].trim().matches("[0-9]{1,9}")))
                throw new IllegalArgumentException("Use páginas como 1,3,5-9.");
            int first=Integer.parseInt(bounds[0].trim()),last=bounds.length==2?Integer.parseInt(bounds[1].trim()):first;
            if(first<1||last<first||last>count)throw new IllegalArgumentException("Páginas válidas: 1 a "+count+".");
            for(int i=first;i<=last;i++)selected.add(i-1);
        }
        return selected.stream().mapToInt(Integer::intValue).toArray();
    }
    static int blockPause(int n){return Math.max(20,Math.min(120,n));}
    static int pagePause(int n){return Math.max(0,Math.min(300,n));}
    static int betweenPages(int requested,boolean longPage){return Math.max(pagePause(requested),longPage?60:0);}
}
