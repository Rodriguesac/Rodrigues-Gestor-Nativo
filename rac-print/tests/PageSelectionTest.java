package br.com.rac.print;
import java.util.Arrays;
public final class PageSelectionTest {
  static void check(String q,int n,int... expected){if(!Arrays.equals(expected,PageSelection.parse(q,n)))throw new AssertionError(q);}
  static void invalid(String q){try{PageSelection.parse(q,9);}catch(IllegalArgumentException ok){return;}throw new AssertionError(q);}
  public static void main(String[] args){
    check("",3,0,1,2);check("todas",2,0,1);check("9",9,8);check("3,1,5-7,3",9,0,2,4,5,6);
    for(String q:new String[]{"0","10","4-2","1,","-2","1-","1--2","a"})invalid(q);
    if(PageSelection.betweenPages(5,true)!=60||PageSelection.betweenPages(90,true)!=90||PageSelection.betweenPages(5,false)!=5||PageSelection.blockPause(0)!=20)throw new AssertionError("pause");
    System.out.println("Page selection and thermal pause OK");
  }
}
