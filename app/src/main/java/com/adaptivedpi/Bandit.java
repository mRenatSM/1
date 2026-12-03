package com.adaptivedpi;
import android.content.SharedPreferences;
import java.util.*;
/** UCB1: exploration of untested arms, exploitation of measured rewards. */
final class Bandit {
 private final SharedPreferences p;
 Bandit(SharedPreferences p){this.p=p;}
 private int n(int i){return p.getInt("n"+i,0);}
 double score(int i,int total){int k=n(i);return k==0?Double.POSITIVE_INFINITY:p.getFloat("mean"+i,0)+Math.sqrt(2*Math.log(Math.max(1,total))/k);}
 List<Integer> order(int count){List<Integer> r=new ArrayList<>();int t=0;for(int i=0;i<count;i++){r.add(i);t+=n(i);}final int total=t;r.sort((a,b)->Double.compare(score(b,total),score(a,total)));return r;}
 void reward(int i,double reward){int k=n(i);float old=p.getFloat("mean"+i,0);p.edit().putInt("n"+i,k+1).putFloat("mean"+i,(float)(old+(reward-old)/(k+1))).apply();}
}
