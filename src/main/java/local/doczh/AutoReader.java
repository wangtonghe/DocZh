package local.doczh;

import com.intellij.codeInsight.hint.HintManager;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.psi.*;
import com.intellij.psi.javadoc.PsiDocComment;
import com.intellij.psi.util.PsiTreeUtil;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.*;
import java.util.List;
import java.util.concurrent.Future;
import javax.swing.Timer;

/** 为主编辑器挂载按需翻译。切换标签、滚动和打开文件共用同一条可见区域处理路径。 */
public final class AutoReader implements EditorFactoryListener {
    private static final Key<Session> SESSION=Key.create("doczh.auto.session");

    @Override public void editorCreated(EditorFactoryEvent event) {
        Editor editor=event.getEditor();
        ApplicationManager.getApplication().invokeLater(() -> attach(editor));
    }

    @Override public void editorReleased(EditorFactoryEvent event) { detach(event.getEditor(),false); }

    static void refresh(Project project) {
        for (Editor e:EditorFactory.getInstance().getAllEditors()) {
            if (e.isDisposed() || (project!=null && project!=e.getProject())) continue;
            detach(e,true);
            attach(e);
        }
    }

    private static void attach(Editor e) {
        if (e.isDisposed() || e.getEditorKind()!=EditorKind.MAIN_EDITOR || e.getUserData(SESSION)!=null
            || !AutoMode.enabled(e.getProject())) return;
        var file=com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getFile(e.getDocument());
        if (file==null || !"java".equalsIgnoreCase(file.getExtension())) return;
        var session=new Session(e);
        e.putUserData(SESSION,session);
        e.getScrollingModel().addVisibleAreaListener(session);
        e.getContentComponent().addHierarchyListener(session);
        e.getDocument().addDocumentListener(session);
        session.schedule();
    }

    private static void detach(Editor e,boolean restore) {
        var session=e.getUserData(SESSION);
        if (session==null) return;
        e.putUserData(SESSION,null);
        session.timer.stop();
        session.cancel();
        e.getScrollingModel().removeVisibleAreaListener(session);
        e.getContentComponent().removeHierarchyListener(session);
        e.getDocument().removeDocumentListener(session);
        if (restore) {
            // 恢复原生文档要在插件折叠移除后执行，不能嵌入同一批折叠操作。
            for (var r:session.generated) if (r.isValid()) Toggle.remove(e,r);
        }
    }

    static void manual(Editor e,int line) {
        Session s=e.getUserData(SESSION);
        if (s!=null) {
            s.seen.add(line);
            if (s.pending==line) { s.cancel(); s.schedule(); }
        }
    }

    /** 状态归属于一个打开的标签页。仅在 EDT 更新折叠，后台请求只使用注释快照。 */
    private static final class Session implements VisibleAreaListener,HierarchyListener,DocumentListener {
        final Editor editor;
        final Settings.Request config=Settings.request();
        // Swing Timer 在 EDT 回调时不保证持有 IntelliJ 读锁。仅在读操作内解析当前可见文档，
        // submit 提交的网络任务只使用字符串快照，不随模型响应等待而持有读锁。
        final Timer timer=new Timer(450,event -> ReadAction.run(this::scan));
        final Set<Integer> seen=new HashSet<>();
        final List<CustomFoldRegion> generated=new ArrayList<>();
        Future<?> task;
        int pending=-1;
        int epoch;
        boolean failed;

        Session(Editor editor) {
            this.editor=editor;
            timer.setRepeats(false);
        }

        boolean active() {
            return !editor.isDisposed() && editor.getUserData(SESSION)==this
                && editor.getContentComponent().isShowing() && AutoMode.enabled(editor.getProject());
        }

        void cancel() {
            epoch++;
            if (task!=null) task.cancel(true);
            task=null;
            pending=-1;
        }

        void schedule() {
            if (!failed && task==null && active()) timer.restart();
        }

        @Override public void visibleAreaChanged(VisibleAreaEvent event) { schedule(); }
        @Override public void hierarchyChanged(HierarchyEvent event) {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED)!=0) schedule();
        }

        @Override public void documentChanged(DocumentEvent event) {
            // 输入期间不自动外发正在编辑的内容。仅在下次主动浏览时重新检查。
            timer.stop();
            cancel();
            seen.clear();
            generated.clear();
        }

        private void scan() {
            ApplicationManager.getApplication().assertReadAccessAllowed();
            if (!active() || failed || task!=null) return;
            var area=editor.getScrollingModel().getVisibleArea();
            if (area.isEmpty()) return;
            var doc=editor.getDocument();
            var manager=PsiDocumentManager.getInstance(editor.getProject());
            if (!manager.isCommitted(doc)) {
                manager.performForCommittedDocument(doc,this::schedule);
                return;
            }
            if (!(manager.getPsiFile(doc) instanceof PsiJavaFile file)) return;
            int bottom=area.y+area.height;
            // 每次仅取下一条仍在屏幕内的注释。折叠后重新计算可见范围，不预排整个文件。
            for (int y=area.y;y<bottom;y+=Math.max(1,editor.getLineHeight())) {
                int line=editor.xyToLogicalPosition(new Point(0,y)).line;
                if (line>=doc.getLineCount()) break;
                if (seen.contains(line)) continue;
                int offset=doc.getLineStartOffset(line), limit=doc.getLineEndOffset(line);
                while (offset<limit && Character.isWhitespace(doc.getCharsSequence().charAt(offset))) offset++;
                if (offset>=limit) continue;
                // IDEA 将渲染后的 Javadoc 表示为自定义折叠。只允许这种折叠，跳过手动收起的代码。
                var collapsed=editor.getFoldingModel().getCollapsedRegionAtOffset(offset);
                if (collapsed!=null && Toggle.renderedItem(collapsed)==null) continue;
                char firstChar=doc.getCharsSequence().charAt(offset);
                if (firstChar!='/' && firstChar!='*' && y!=area.y) continue;
                var comment=PsiTreeUtil.getParentOfType(file.findElementAt(offset),PsiDocComment.class,false);
                if (comment==null) continue;
                var owner=comment.getOwner();
                if (!(owner instanceof PsiMethod) && !(owner instanceof PsiClass)) continue;
                var range=comment.getTextRange();
                int first=doc.getLineNumber(range.getStartOffset()), last=doc.getLineNumber(range.getEndOffset());
                if (!seen.add(first) || range.getLength()<5 || range.getLength()>12000) continue;
                String indent=doc.getCharsSequence().subSequence(doc.getLineStartOffset(first),range.getStartOffset()).toString();
                if (!indent.isBlank() || !doc.getCharsSequence().subSequence(range.getEndOffset(),doc.getLineEndOffset(last)).toString().isBlank()) continue;
                String raw=comment.getText();
                if (!raw.startsWith("/**") || !raw.endsWith("*/")) continue;
                submit(first,last,indent,raw,doc.getModificationStamp());
                return;
            }
        }

        void submit(int first,int last,String indent,String raw,long stamp) {
            var app=ApplicationManager.getApplication();
            int token=++epoch;
            pending=first;
            task=app.executeOnPooledThread(() -> {
                try {
                    var lines=new Translator(config.load()).translate(raw);
                    app.invokeLater(() -> {
                        if (!finish(token,stamp)) return;
                        int start=editor.logicalPositionToXY(new LogicalPosition(first,0)).y;
                        int end=editor.logicalPositionToXY(new LogicalPosition(last,0)).y+editor.getLineHeight();
                        var region=editor.getFoldingModel().getCollapsedRegionAtOffset(editor.getDocument().getLineStartOffset(first));
                        if (region instanceof CustomFoldRegion rendered) end=Math.max(end,start+rendered.getHeightInPixels());
                        Rectangle view=editor.getScrollingModel().getVisibleArea();
                        if (end>view.y && start<view.y+view.height) {
                            var fold=Toggle.show(editor,first,last,indent,lines);
                            if (fold!=null) generated.add(fold);
                        } else seen.remove(first);
                        schedule();
                    });
                } catch (Exception ex) {
                    app.invokeLater(() -> {
                        if (!finish(token,stamp)) return;
                        if (ex instanceof Translator.Skipped) { schedule(); return; }
                        failed=true;
                        HintManager.getInstance().showInformationHint(editor,"自动翻译已暂停，请检查注译设置后重新开启");
                    });
                }
            });
        }

        boolean finish(int token,long stamp) {
            if (epoch!=token) return false;
            task=null;
            if (!active() || !config.current() || editor.getDocument().getModificationStamp()!=stamp) {
                seen.remove(pending);
                pending=-1;
                return false;
            }
            pending=-1;
            return true;
        }
    }
}
