package cn.xiaojing.duo;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.geom.*;

/** Headless Java2D rendering of the same commands. Fonts and filters differ from Android. */
final class Desktop implements Drawing {
    private final BufferedImage image;
    private final Graphics2D g;
    private boolean centered;

    Desktop(int w,int h){
        image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        g=image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    }
    public void background(int argb){
        centered=false;
        g.setColor(new Color(argb));
        g.fillRect(0,0,W,H);
    }
    public void color(int argb){g.setColor(new Color(argb,true));}
    public void alpha(int value){color((g.getColor().getRGB()&0xffffff)|(value<<24));}
    public void font(int size,Face face){
        g.setFont(new Font(face==Face.MONOSPACE?"Monospaced":"Dialog",
                face==Face.BOLD?Font.BOLD:Font.PLAIN,size));
    }
    public void center(){centered=true;}
    public void rect(float x,float y,float right,float bottom){
        g.fill(new Rectangle2D.Float(x,y,right-x,bottom-y));
    }
    public void circle(float x,float y,float radius){
        g.fill(new Ellipse2D.Float(x-radius,y-radius,2*radius,2*radius));
    }
    public void text(String text,float x,float y){
        if(g.getFont().canDisplayUpTo(text)!=-1)throw new IllegalStateException("Missing Chinese font");
        g.drawString(text,centered?x-g.getFontMetrics().stringWidth(text)/2f:x,y);
    }
    private int[] sample(Desktop src){
        int w=image.getWidth(),h=image.getHeight();
        g.drawImage(src.image,0,0,w,h,null);
        int[] a=image.getRGB(0,0,w,h,null,0,w);
        for(int i=0;i<a.length;i++){
            int p=a[i];
            a[i]=((p>>16)&255)+2*((p>>8)&255)+(p&255);
        }
        return a;
    }
    public static void main(String[] args) {
        Desktop image=new Desktop(W,H),tiny=new Desktop(80,48),full=new Desktop(320,180);
        for(int k=0;k<Scenes.KINDS.length;k++){
            for(int s=0;s<Scenes.count(k);s++){
                if(s>=Scenes.DEV && args.length==0)continue;
                int[][] v=new int[3][],t=new int[3][];
                for(int i=0;i<3;i++){
                    Scenes.draw(image,k,s,i);
                    v[i]=full.sample(image);
                    t[i]=tiny.sample(image);
                }
                boolean line=Flash.line(v[0],v[1],null,320);
                System.out.printf("%s %d %s %s %s %s %s %s%n",Scenes.KINDS[k],s,Scenes.target(k),
                        !PageHistory.sameLine(t[0],t[1]),Detail.candidate(v[0],v[1],320),
                        line,line && Flash.line(v[0],v[1],v[2],320),
                        line && Flash.line(v[0],v[1],v[2],320,true));
            }
        }
    }
}
