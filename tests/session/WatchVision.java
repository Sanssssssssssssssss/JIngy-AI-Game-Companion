package cn.xiaojing.duo;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.json.*;

/** Original test cards for the actual image path. No player screenshots, account or network. */
final class WatchVision {
    static byte[] card(JSONArray frame)throws Exception{
        if("@jpeg".equals(frame.optString(0))){
            String folder=System.getenv("JINGY_BENCH_STILLS"),file=frame.getString(1);
            if(folder==null||frame.length()!=2||!file.matches("[a-zA-Z0-9_-]+[.]jpe?g"))
                throw new IllegalArgumentException("Use --stories and a local JPEG name");
            Path root=Path.of(folder).toRealPath(),path=root.resolve(file).toRealPath();
            if(!root.equals(path.getParent())||!Files.isRegularFile(path)||Files.size(path)>1024*1024)
                throw new IllegalArgumentException("Expected a small still beside the story");
            // Send the pixels through the same encoder, without EXIF or the file name.
            BufferedImage still=ImageIO.read(path.toFile());
            if(still==null)throw new IllegalArgumentException("Cannot decode still");
            return jpeg(still);
        }
        if(frame.length()<2)throw new IllegalArgumentException("A test card needs a title and caption");
        String[] lines=new String[frame.length()-1];
        for(int i=0;i<lines.length;i++)lines[i]=frame.getString(i+1);
        return card(frame.getString(0),lines);
    }
    static byte[] card(String label,String... lines)throws Exception{
        BufferedImage picture=new BufferedImage(800,450,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=picture.createGraphics();
        try{
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0,0,new Color(0x182949),800,450,new Color(0x533455)));
            g.fillRect(0,0,800,450);
            Font heading=new Font(Font.DIALOG,Font.BOLD,29);
            int width=Math.max(195,g.getFontMetrics(heading).stringWidth(label)+36);
            if(width>712)throw new IllegalArgumentException("Test card title too long: "+label);
            Font caption=new Font(Font.DIALOG,Font.BOLD,38);
            java.util.List<java.awt.font.TextLayout> rows=new ArrayList<>();
            for(String line:lines){
                if(line.isEmpty())continue;
                java.text.AttributedString text=new java.text.AttributedString(line);
                text.addAttribute(java.awt.font.TextAttribute.FONT,caption);
                java.awt.font.LineBreakMeasurer wrap=new java.awt.font.LineBreakMeasurer(
                    text.getIterator(),java.text.BreakIterator.getLineInstance(Locale.CHINESE),g.getFontRenderContext());
                while(wrap.getPosition()<line.length())rows.add(wrap.nextLayout(712));
            }
            int shift=52*Math.max(0,rows.size()-1);
            if(shift>225)throw new IllegalArgumentException("Test card caption does not fit: "+label);
            g.setColor(new Color(0xffd38e));
            g.fillRoundRect(44,242-shift,width,58,22,22);
            g.setFont(heading);
            g.setColor(new Color(0x222744));
            g.drawString(label,62,281-shift);
            g.setColor(Color.WHITE);
            for(int i=0;i<rows.size();i++)rows.get(i).draw(g,44,372-shift+52*i);
        }finally{g.dispose();}
        return jpeg(picture);
    }
    private static byte[] jpeg(BufferedImage picture)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        if(!ImageIO.write(picture,"jpeg",out))throw new IllegalArgumentException("Expected RGB still");
        return out.toByteArray();
    }
    static int[] sample(byte[] jpeg)throws Exception{
        BufferedImage picture=ImageIO.read(new java.io.ByteArrayInputStream(jpeg));
        BufferedImage small=new BufferedImage(80,48,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=small.createGraphics();
        try{g.drawImage(picture,0,0,80,48,null);}finally{g.dispose();}
        int[] luma=small.getRGB(0,0,80,48,null,0,80);
        for(int i=0;i<luma.length;i++){
            int v=luma[i];
            luma[i]=((v>>16)&255)+2*((v>>8)&255)+(v&255);
        }
        assert WatchFrames.usable(luma);
        return luma;
    }
}
