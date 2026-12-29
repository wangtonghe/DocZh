package local.doczh;

import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.editor.markup.TextAttributes;
import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

/** 多行折叠绘制器，按编辑器宽度排版，使用系统字体补足中文字符。 */
final class ChineseView implements CustomFoldRegionRenderer {
    private final List<String> rows = new ArrayList<>();
    private final int indent;
    private int width;

    ChineseView(Editor editor,String leading,List<String> lines) {
        FontMetrics fm = editor.getContentComponent().getFontMetrics(font(editor));
        indent = leading.replace("\t"," ".repeat(editor.getSettings().getTabSize(editor.getProject()))).length();
        int viewport = editor.getScrollingModel().getVisibleArea().width;
        int limit = Math.max(300,(viewport==0 ? 960 : viewport)-48-indent*fm.charWidth(' '));
        rows.add("/**");
        for (String s : lines) {
            StringBuilder row = new StringBuilder(" * ");
            int used = fm.stringWidth(" * ");
            var tokens = java.util.regex.Pattern.compile("[a-zA-Z0-9_.$#()]+|.").matcher(s);
            while (tokens.find()) {
                String token = tokens.group();
                if (used+fm.stringWidth(token)>limit && row.length()>3) {
                    rows.add(row.toString());
                    row = new StringBuilder(" *   ");
                    used = fm.stringWidth(" *   ");
                }
                row.append(token);
                used+=fm.stringWidth(token);
            }
            rows.add(row.toString());
        }
        rows.add(" */");
        for (String row : rows) width = Math.max(width,fm.stringWidth(row)+indent*fm.charWidth(' '));
    }

    private static Font font(Editor e) {
        Font f = e.getColorsScheme().getFont(EditorFontType.PLAIN);
        return f.canDisplay('译') ? f : new Font(Font.MONOSPACED,Font.PLAIN,f.getSize()).deriveFont(f.getSize2D());
    }

    @Override public int calcWidthInPixels(CustomFoldRegion r) { return width; }
    @Override public int calcHeightInPixels(CustomFoldRegion r) { return rows.size()*r.getEditor().getLineHeight(); }
    @Override public void paint(CustomFoldRegion r,Graphics2D g,Rectangle2D area,TextAttributes attributes) {
        Editor e = r.getEditor();
        Graphics2D copy = (Graphics2D)g.create();
        try {
            copy.setFont(font(e));
            var scheme = e.getColorsScheme();
            var style = scheme.getAttributes(DefaultLanguageHighlighterColors.DOC_COMMENT);
            copy.setColor(style==null || style.getForegroundColor()==null ? scheme.getDefaultForeground() : style.getForegroundColor());
            int x = (int)area.getX()+indent*copy.getFontMetrics().charWidth(' ');
            int y = (int)area.getY()+e.getAscent();
            for (String row : rows) {
                copy.drawString(row,x,y);
                y+=e.getLineHeight();
            }
        } finally { copy.dispose(); }
    }
}
