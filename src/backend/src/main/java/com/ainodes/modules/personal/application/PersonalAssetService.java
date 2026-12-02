package com.ainodes.modules.personal.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import java.io.*;
import java.util.*;
import static com.ainodes.modules.personal.application.PersonalSupport.*;

@Service
public class PersonalAssetService {
    public static final int MAX_BYTES=5*1024*1024;
    private final JdbcTemplate jdbc;private final PersonalSupport auth;
    public PersonalAssetService(JdbcTemplate jdbc,PersonalSupport auth) { this.jdbc=jdbc;this.auth=auth; }
    public record Asset(byte[] bytes,String mediaType) {}
    @Transactional
    public Map<String,Object> upload(String actor,byte[] bytes,String claimedType) {
        auth.account(actor,true);
        Asset safe=sanitize(bytes,claimedType);
        if(auth.count("select coalesce(sum(octet_length(bytes)),0) from personal_assets where owner_account_id=?",actor)+safe.bytes.length>100L*1024*1024)
            throw error(413,"个人图片总量最多 100 MB");
        String id=UUID.randomUUID().toString();
        jdbc.update("insert into personal_assets(id,owner_account_id,media_type,bytes) values(?,?,?,?)",id,actor,safe.mediaType,safe.bytes);
        return Map.of("id",id,"mediaType",safe.mediaType,"size",safe.bytes.length,"url","/api/personal/assets/"+id);
    }
    public static Asset sanitize(byte[] bytes,String claimedType) {
        if(bytes==null||bytes.length==0||bytes.length>MAX_BYTES) throw error(413,"图片必须为 1 字节至 5 MB");
        if(!Set.of("image/png","image/jpeg").contains(claimedType==null?"":claimedType)) throw error(400,"仅支持 PNG 或 JPEG 图片");
        try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers=ImageIO.getImageReaders(input);
            if(!readers.hasNext()) throw error(400,"图片内容无法解码");
            ImageReader reader=readers.next();
            try {
                reader.setInput(input);String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                String mime=switch(format){case "png"->"image/png";case "jpeg","jpg"->"image/jpeg";default->throw error(400,"图片格式不受支持");};
                if(!mime.equals(claimedType)) throw error(400,"图片内容与 MIME 类型不一致");
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width<1||height<1||width>4096||height>4096||(long)width*height>16_000_000) throw error(400,"图片尺寸最多 4096×4096 且不超过 1600 万像素");
                var decoded=reader.read(0);var output=new ByteArrayOutputStream();
                if(!ImageIO.write(decoded,format,output)) throw error(400,"图片转换失败");
                byte[] clean=output.toByteArray();if(clean.length>MAX_BYTES) throw error(413,"处理后的图片超过 5 MB");
                return new Asset(clean,mime); // Re-encode pixels, discarding metadata and appended executable/polyglot bytes.
            } finally { reader.dispose(); }
        } catch(IOException e) { throw error(400,"图片内容损坏"); }
    }
    @Transactional(readOnly=true)
    public Asset owned(String actor,String id) { auth.account(actor,false);return read(id,actor); }
    public Asset read(String id,String owner) {
        return jdbc.query("select bytes,media_type from personal_assets where id=? and owner_account_id=?",(r,n)->new Asset(r.getBytes(1),r.getString(2)),id,owner)
            .stream().findFirst().orElseThrow(()->error(404,"图片不存在"));
    }
}
