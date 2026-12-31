package local.doczh;

import com.intellij.codeInsight.hint.HintManager;
import com.intellij.codeInsight.documentation.render.DocRenderItem;
import com.intellij.codeInsight.documentation.render.DocRenderer;
import com.intellij.codeInsight.documentation.render.MutableDocRenderItem;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.editor.ex.util.EditorUtil;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.util.Key;
import com.intellij.psi.*;
import com.intellij.psi.javadoc.PsiDocComment;
import com.intellij.psi.util.PsiTreeUtil;
import java.util.List;

/** 在当前编辑器中按需切换注释，后台翻译不持有 PSI，也不写 Document。 */
public final class Toggle extends DumbAwareAction {
    private static final Key<DocRenderItem> ORIGINAL = Key.create("doczh.original.render");
    private static final Key<Boolean> BUSY = Key.create("doczh.busy");
    private static final Key<Boolean> LISTENING = Key.create("doczh.listening");

    @Override public ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }

    @Override public void update(AnActionEvent event) {
        event.getPresentation().setEnabledAndVisible(event.getData(CommonDataKeys.EDITOR)!=null
            && event.getData(CommonDataKeys.PSI_FILE) instanceof PsiJavaFile);
    }

    @Override public void actionPerformed(AnActionEvent event) {
        Editor editor = event.getData(CommonDataKeys.EDITOR);
        PsiFile file = event.getData(CommonDataKeys.PSI_FILE);
        if (editor==null || file==null) return;
        int pos = editor.getCaretModel().getOffset();
        Document doc = editor.getDocument();
        int line = doc.getLineNumber(pos);
        for (FoldRegion r : editor.getFoldingModel().getAllFoldRegions()) {
            if (ours(r) && line>=doc.getLineNumber(r.getStartOffset()) && line<=doc.getLineNumber(r.getEndOffset())) {
                AutoReader.manual(editor,doc.getLineNumber(r.getStartOffset()));
                remove(editor,r);
                return;
            }
        }
        PsiDocComment comment = find(file,pos);
        if (comment==null) { hint(editor,"请将光标放在 JavaDoc 或对应的方法中"); return; }
        int start = comment.getTextRange().getStartOffset();
        int end = comment.getTextRange().getEndOffset();
        int first = doc.getLineNumber(start), last = doc.getLineNumber(end);
        int from = doc.getLineStartOffset(first);
        String indent = doc.getCharsSequence().subSequence(from,start).toString();
        // 整行折叠不能覆盖同一行的声明或其他代码。
        if (!indent.isBlank() || !doc.getCharsSequence().subSequence(end,doc.getLineEndOffset(last)).toString().isBlank()) {
            hint(editor,"注释与代码共用一行，无法安全覆盖"); return;
        }
        for (FoldRegion r : editor.getFoldingModel().getAllFoldRegions()) {
            if (ours(r) && r.getStartOffset()==from) { AutoReader.manual(editor,first); remove(editor,r); return; }
        }
        if (editor.getUserData(BUSY)!=null) { hint(editor,"正在翻译，请稍候"); return; }
        String raw = comment.getText();
        if (!raw.startsWith("/**") || !raw.endsWith("*/") || raw.length()<5 || raw.length()>12000) {
            hint(editor,"仅支持 12000 字符以内的完整 /** … */ 注释"); return;
        }
        AutoReader.manual(editor,first);
        long stamp = doc.getModificationStamp();
        var config = Settings.request();
        editor.putUserData(BUSY,true);
        hint(editor,"正在翻译 JavaDoc…");
        var app = ApplicationManager.getApplication();
        app.executeOnPooledThread(() -> {
            try {
                var lines = new Translator(config.load()).translate(raw);
                app.invokeLater(() -> {
                    editor.putUserData(BUSY,null);
                    if (editor.isDisposed()) return;
                    if (!config.current()) { hint(editor,"接口配置已变更，请重新翻译"); return; }
                    if (doc.getModificationStamp()!=stamp) { hint(editor,"源码已变化，请重新翻译"); return; }
                    if (show(editor,first,last,indent,lines)==null) hint(editor,"存在折叠冲突，请展开原始注释并关闭文档渲染后重试");
                });
            } catch (Exception ex) {
                app.invokeLater(() -> {
                    editor.putUserData(BUSY,null);
                    if (editor.isDisposed()) return;
                    if (!config.current()) { hint(editor,"接口配置已变更，请重新翻译"); return; }
                    hint(editor,ex instanceof IllegalArgumentException ? ex.getMessage()
                        : "翻译失败，请在设置 → 工具 → 注译 测试连接");
                });
            }
        });
    }

    static PsiDocComment find(PsiFile file,int offset) {
        PsiElement element = file.findElementAt(offset);
        if (element instanceof PsiWhiteSpace) element = PsiTreeUtil.nextVisibleLeaf(element);
        PsiDocComment direct = PsiTreeUtil.getParentOfType(element,PsiDocComment.class,false);
        if (direct!=null) return direct;
        PsiDocCommentOwner owner = PsiTreeUtil.getParentOfType(element,PsiDocCommentOwner.class,false);
        return owner==null ? null : owner.getDocComment();
    }

    private static boolean ours(FoldRegion r) {
        return r.isValid() && r instanceof CustomFoldRegion c && c.getRenderer() instanceof ChineseView;
    }

    static DocRenderItem renderedItem(FoldRegion region) {
        if (region instanceof CustomFoldRegion custom && custom.getRenderer() instanceof DocRenderer renderer)
            return renderer.getItem();
        return null;
    }

    private static void restore(DocRenderItem item) {
        if (item!=null && item.getHighlighter().isValid() && item.getFoldRegion()==null) item.toggle();
    }

    static void remove(Editor e,FoldRegion r) {
        var original=r.getUserData(ORIGINAL);
        var folding = e.getFoldingModel();
        folding.runBatchFoldingOperation(() -> folding.removeFoldRegion(r));
        restore(original);
    }

    static CustomFoldRegion show(Editor e,int first,int last,String indent,List<String> lines) {
        var folding = e.getFoldingModel();
        var view = new ChineseView(e,indent,lines);
        CustomFoldRegion[] added = new CustomFoldRegion[1];
        // 在译文通过校验后才让出原来的渲染区域。失败或切回英文时还原这一条，不更改 IDE 偏好。
        var doc=e.getDocument();
        var region=folding.getCollapsedRegionAtOffset(doc.getLineStartOffset(first)+indent.length());
        var original=renderedItem(region);
        if (region!=null && (original==null || doc.getLineNumber(region.getStartOffset())!=first
            || doc.getLineNumber(region.getEndOffset())!=last)) return null;
        if (original!=null) {
            // 仅对单条注释打开渲染时，IDE 会在切换时清空 HTML。保留原文以便立即恢复。
            String html=original.getTextToRender();
            original.toggle();
            if (html!=null && original instanceof MutableDocRenderItem mutable && original.getTextToRender()==null)
                mutable.setTextToRender(html);
        }
        try {
            folding.runBatchFoldingOperation(() -> added[0]=folding.addCustomLinesFolding(first,last,view));
        } finally {
            if (added[0]==null) restore(original);
        }
        if (added[0]==null) return null;
        if (original!=null) added[0].putUserData(ORIGINAL,original);
        if (e.getUserData(LISTENING)==null) {
            e.putUserData(LISTENING,true);
            // 编辑发生后撤销旧译文，避免在变化的代码上展示过期内容。
            DocumentListener listener = new DocumentListener() {
                @Override public void documentChanged(DocumentEvent event) {
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (!e.isDisposed()) for (FoldRegion r : folding.getAllFoldRegions()) if (ours(r)) remove(e,r);
                    });
                }
            };
            e.getDocument().addDocumentListener(listener);
            EditorUtil.disposeWithEditor(e,() -> e.getDocument().removeDocumentListener(listener));
        }
        return added[0];
    }

    private static void hint(Editor e,String text) { HintManager.getInstance().showInformationHint(e,text); }
}
