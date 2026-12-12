package io.github.gjaku1031.pocketop.input;

/**
 * 배열마다 자리별로 찍히는 글자. tools/dev/keyboard-glyphs.py 가 만든 파일이다: 손으로 고치지 않는다.
 * 원천: xkeyboard-config 2.46 (X11·MIT 계열 라이선스, docs/third-party.md). 배열 목록은 {@link KeyboardLayout}.
 * 자리의 차례는 {@link KeyLocations#SLOTS}: 숫자 줄 13, 글자 줄 12·11·10.
 */
final class KeyboardGlyphs {
    private KeyboardGlyphs() { }

    /** 한 줄의 자리 수 */
    static final int SLOTS = 46;
    /** 그 자리에 글자가 없다 */
    static final char NONE = '\u2400';
    /** 죽은 키 (다음 글자에 붙는 악센트). 어느 악센트인지는 가르지 않는다 */
    static final char DEAD = '\u2401';

    /** 설정 값, 기본, Shift, AltGr */
    private static final String[][] TABLE = {
        {"us", "`1234567890-=qwertyuiop[]asdfghjkl;'zxcvbnm,./",
                "~!@#$%^&*()_+QWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>?",
                "␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀"},
        {"us-intl", "␁1234567890-=qwertyuiop[]asdfghjkl;␁zxcvbnm,./",
                "␁!@#$%␁&*()_+QWERTYUIOP{}ASDFGHJKL:␁ZXCVBNM<>?",
                "`¡²³¤€¼½¾‘’¥×äåé®þüúíóö«»áßðëghïœø¶'æ·©vbñµç␁¿"},
        {"gb", "`1234567890-=qwertyuiop[]asdfghjkl;'zxcvbnm,./",
                "¬!\"£$%^&*()_+QWERTYUIOP{}ASDFGHJKL:@ZXCVBNM<>?",
                "|¹²³€½¾{[]}\\␁@ſe¶ŧ←↓→øþ␁␁æßðđŋħ␁ĸł␁␁«»¢„“”µ•·␁"},
        {"de", "␁1234567890ß␁qwertzuiopü+asdfghjklöäyxcvbnm,.-",
                "°!\"§$%&/()=?␁QWERTZUIOPÜ*ASDFGHJKLÖÄYXCVBNM;:_",
                "′¹²³¼½¬{[]}\\␁@ſ€¶ŧ←↓→øþ␁~æſðđŋħ␁ĸł␁␁»«¢„“”µ·…–"},
        {"fr", "²&é\"'(-è_çà)=azertyuiop␁$qsdfghjklmùwxcvbn,;:!",
                "~1234567890°+AZERTYUIOP␁£QSDFGHJKLM%WXCVBN?./§",
                "¬¹~#{[|`\\^@]}æ«€¶ŧ←↓→øþ␁¤@ßðđŋħ␁ĸłµ␁ł»¢„“”␁•·␁"},
        {"es", "º1234567890'¡qwertyuiop␁+asdfghjklñ␁zxcvbnm,.-",
                "ª!\"·$%&/()=?¿QWERTYUIOP␁*ASDFGHJKLÑ␁ZXCVBNM;:_",
                "\\|@#~½¬{[]}\\␁@ſ€¶ŧ←↓→øþ[]æßðđŋħ␁ĸł␁{«»¢„“”µ•·␁"},
        {"it", "\\1234567890'ìqwertyuiopè+asdfghjklòàzxcvbnm,.-",
                "|!\"£$%&/()=?^QWERTYUIOPé*ASDFGHJKLç°ZXCVBNM;:_",
                "¬¹²³¼½¬{[]}`~@ſ€¶ŧ←↓→øþ[]æßðđŋħ␁ĸł@#«»¢“”ñµ␁·␁"},
        {"pt", "\\1234567890'«qwertyuiop+␁asdfghjklçºzxcvbnm,.-",
                "|!\"#$%&/()=?»QWERTYUIOP*␁ASDFGHJKLÇªZXCVBNM;:_",
                "¬¹@£§½¬{[]}\\␁@ſ€¶ŧ←↓→øþ␁␁æßðđŋħ␁ĸł␁␁«»¢„“”µ•·␁"},
        {"br", "'1234567890-=qwertyuiop␁[asdfghjklç␁zxcvbnm,.;",
                "\"!@#$%␁&*()_+QWERTYUIOP␁{ASDFGHJKLÇ␁ZXCVBNM<>:",
                "¬¹²³£¢¬{[]}\\§/?°®ŧ←↓→øþ´ªæßðđŋħ␁ĸł␁~«»©„“”µ•·␁"},
        {"latam", "|1234567890'¿qwertyuiop␁+asdfghjklñ{zxcvbnm,.-",
                "°!\"#$%&/()=?¡QWERTYUIOP␁*ASDFGHJKLÑ[ZXCVBNM;:_",
                "¬|@·~½¬{[]}\\␁@ſ€¶ŧ←↓→øþ␁~æßðđŋħ␁ĸł~␁«»¢„“”µ•·␁"},
        {"ch", "§1234567890'␁qwertzuiopü␁asdfghjklöäyxcvbnm,.-",
                "°+\"*ç%&/()=?␁QWERTZUIOPè!ASDFGHJKLéàYXCVBNM;:_",
                "¬|@#¼½¬|¢]}␁␁@ſ€¶ŧ←↓→œþ[]æßðđŋħ␁ĸł␁{«»¢„“”µ•·␁"},
        {"ch-fr", "§1234567890'␁qwertzuiopè␁asdfghjkléàyxcvbnm,.-",
                "°+\"*ç%&/()=?␁QWERTZUIOPü!ASDFGHJKLöäYXCVBNM;:_",
                "¬|@#¼½¬|¢]}␁␁@ſ€¶ŧ←↓→œþ[]æßðđŋħ␁ĸł␁{«»¢„“”µ•·␁"},
        {"be", "²&é\"'(§è!çà)-azertyuiop␁$qsdfghjklmùwxcvbn,;:=",
                "³1234567890°_AZERTYUIOP␁*QSDFGHJKLM%WXCVBN?./+",
                "¬|@#¼½^{[{}\\␁@ſ€¶ŧ←↓→œþ[]æßðđŋħ␁ĸł␁␁«»¢„“”␁•·␁"},
        {"nl", "@1234567890/°qwertyuiop␁*asdfghjkl+␁zxcvbnm,.-",
                "§!\"#$%&_()'?␁QWERTYUIOP␁|ASDFGHJKL±␁ZXCVBNM;:=",
                "¬¹²³¼½¾£{}°\\␁@ſ€¶þÿüïò¶~␁áßðªŋħ␁ĸł␁'«»¢“”ñμ¸·\u00ad"},
        {"dk", "½1234567890+␁qwertyuiopå␁asdfghjklæøzxcvbnm,.-",
                "§!\"#¤%&/()=?␁QWERTYUIOPÅ␁ASDFGHJKLÆØZXCVBNM;:_",
                "¾¡@£$½¥{[]}±|@ſ€®þ←↓→œþ␁␁ªßðđŋħ␁ĸł␁␁«»©„“”µ␁·␁"},
        {"no", "|1234567890+\\qwertyuiopå␁asdfghjkløæzxcvbnm,.-",
                "§!\"#¤%&/()=?␁QWERTYUIOPÅ␁ASDFGHJKLØÆZXCVBNM;:_",
                "¦¡@£$½¥{[]}±␁@ſ€®þ←↓→œπ␁␁ªßðđŋħ␁ĸł␁␁«»©„“”µ␁…–"},
        {"se", "§1234567890+␁qwertyuiopå␁asdfghjklöäzxcvbnm,.-",
                "½!\"#¤%&/()=?␁QWERTYUIOPÅ␁ASDFGHJKLÖÄZXCVBNM;:_",
                "¶¡@£$€¥{[]}\\±ωσ€®þ←↓→œπ␁␁ªßðđŋħ␁ĸłøæ«»©„“”µ␁·␁"},
        {"fi", "§1234567890+␁qwertyuiopå␁asdfghjklöäzxcvbnm,.-",
                "½!\"#¤%&/()=?␁QWERTYUIOPÅ␁ASDFGHJKLÖÄZXCVBNM;:_",
                "␁␀@£$‰‚{[]}\\␁qw€rþyuıœ␁␁␁əßðfghjĸ␁øæʒ×cvbŋµ’␁–"},
        {"is", "␁1234567890ö-qwertyuiopð'asdfghjklæ␁zxcvbnm,.þ",
                "␁!\"#$%&/()=Ö_QWERTYUIOPÐ?ASDFGHJKLÆ␁ZXCVBNM;:Þ",
                "¬¹²³¼½¬{[]}\\␁@ſ€¶ŧ←↓→ø|␁~æß„đŋħ␁ĸł^␁«»¢„“”µ•·␁"},
        {"pl", "`1234567890-=qwertyuiop[]asdfghjkl;'zxcvbnm,./",
                "~!@#$%^&*()_+QWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>?",
                "¬≠²³¢€½§·«»–␁πœę©ß←↓→óþ␁␁ąśðæŋ’ə…ł␁␁żźć„”ńµ≤≥␁"},
        {"cz", ";+ěščřžýáíé=␁qwertzuiopú)asdfghjklů§yxcvbnm,.-",
                "␁1234567890%␁QWERTZUIOP/(ASDFGHJKL\"!YXCVBNM?:_",
                "`!@#$%^&*{}\\␁\\|€¶ŧ←↓→øþ[]~đĐ[]`'łŁ$'°#&@{}^<>*"},
        {"sk", ";+ľščťžýáíé=␁qwertzuiopúäasdfghjklô§yxcvbnm,.-",
                "␁1234567890%␁QWERTZUIOP/(ASDFGHJKL\"!YXCVBNM?:_",
                "`!@#$%^&*{}\\␁\\|€¶ŧ←↓→øþ[]~đĐ[]`'łŁ$'°#&@{}^<>*"},
        {"hu", "0123456789öüóqwertzuiopőúasdfghjkléáyxcvbnm,.-",
                "§'\"+!%/=()ÖÜÓQWERTZUIOPŐÚASDFGHJKLÉÁYXCVBNM?:_",
                "¬~␁^␁␁␁`␁␁␁␁␁\\|Ä¶ŧ–€Í„”÷×äđĐ[]ħíłŁ$ß>#&@{}<;>*"},
        {"ro", "`1234567890-=qwertyuiop[]asdfghjkl;'zxcvbnm,./",
                "~!@#$%^&*()_+QWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>?",
                "␀␁␁␁␁␁␁␁␁␁␁␁␁âß€␀ț␀␀î␀§„”ășđ␀␀␀␀␀ł␀␀␀␀©␀␀␀␀«»␀"},
        {"hr", "`1234567890'+qwertzuiopšđasdfghjklčćyxcvbnm,.-",
                "~!\"#$%&/()=?*QWERTZUIOPŠĐASDFGHJKLČĆYXCVBNM;:_",
                "¬~␁^␁°␁`␁␁␁␁␁\\|€¶ŧ←↓→øþ÷×æ„”[]ħ␁łł␁ß‘’¢@{}§<>␁"},
        {"si", "¸1234567890'+qwertzuiopšđasdfghjklčćyxcvbnm,.-",
                "¨!\"#$%&/()=?*QWERTZUIOPŠĐASDFGHJKLČĆYXCVBNM;:_",
                "␀␁␁␁␁␁␁␁␁␁␁␁␁\\|€¶ŧ←↓→øþ÷×æ„“[]ħ␁łł␁ß‘’¢@{}§<>—"},
        {"ee", "␁1234567890+␁qwertyuiopüõasdfghjklöäzxcvbnm,.-",
                "␁!\"#¤%&/()=?␁QWERTYUIOPÜÕASDFGHJKLÖÄZXCVBNM;:_",
                "•¹@£$€¬{[]}\\`@ß€¶ŧ←↓→øþ␁§æšðđŋħ␁ĸł␁^ž»¢„“”µ<>|"},
        {"lv", "`1234567890-=qwertyuiop[]asdfghjkl;'zxcvbnm,./",
                "~!@#$%^&*()_+QWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>?",
                "´¹²³€½¾{[]}\\–qwēŗtyūīōp«»āšdfģhjķļ;“žxčvbņm•·/"},
        {"lt", "`ąčęėįšųū„“-žqwertyuiop[]asdfghjkl;'zxcvbnm,./",
                "~ĄČĘĖĮŠŲŪ()_ŽQWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>?",
                "´1234567890–=@ſ€¶ŧ←↓→øþ␁␁æßðđŋħ␁ĸł␁␁«»¢„“”µ•·␁"},
        {"tr", "\"1234567890*-qwertyuıopğüasdfghjklşizxcvbnmöç.",
                "é!'^+%&/()=?_QWERTYUIOPĞÜASDFGHJKLŞİZXCVBNMÖÇ:",
                "<>£#$½¾{[]}\\|@␀€¶₺←ûîô␀␁~âß␀ª␀␀␁␀␀´'«»¢„“”µ×·␁"},
        {"ca", "#1234567890-=qwertyuiop␁␁asdfghjkl;␁zxcvbnm,.é",
                "|!\"/$%?&*()_+QWERTYUIOP␁␁ASDFGHJKL:␁ZXCVBNM'.É",
                "\\±@£¢¤¬¦²³¼½¾␀␀€␀␀¥␀␀§¶[]␀␀␀␀␀␀␀␀␀~{␀␀␀␀␀␀µ¯\u00ad␁"},
        {"jp", "␀1234567890-^qwertyuiop@[asdfghjkl;:zxcvbnm,./",
                "␀!\"#$%&'()~=~QWERTYUIOP`{ASDFGHJKL+*ZXCVBNM<>?",
                "␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀"},
        {"dvorak", "`1234567890[]',.pyfgcrl/=aoeuidhtns-;qjkxbmwvz",
                "~!@#$%^&*(){}\"<>PYFGCRL?+AOEUIDHTNS_:QJKXBMWVZ",
                "␁␀␀␀␀␀␁␀␀␁␀␀␁␁␁␁␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␀␁␀␀␀␀␀␀␀␀␀"},
        {"colemak", "`1234567890-=qwfpgjluy;[]arstdhneio'zxcvbkm,./",
                "~!@#$%^&*()_+QWFPGJLUY:{}ARSTDHNEIO\"ZXCVBKM<>?",
                "␁¡ºª¢€ħðþ‘’–×äåãø␁đłúüö«»á␁ß␁␁␁ñéíóõæ␁çœ␁␁␁␁␁¿"},
    };

    /** 그 배열의 글자 셋(기본·Shift·AltGr). 표에 없으면 null */
    static String[] of(String id) {
        for (String[] row : TABLE) if (row[0].equals(id)) return new String[] {row[1], row[2], row[3]};
        return null;
    }
}
