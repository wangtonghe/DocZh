package local.doczh;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.*;

/** 将自动外发授权限定到本机当前项目和用户选择的接口，避免项目文件自行开启。 */
public final class AutoMode extends ToggleAction implements DumbAware {
    private static String key(Project project) { return "doczh.auto."+project.getLocationHash(); }

    static boolean enabled(Project project) {
        return project!=null && !project.isDisposed() && !Settings.address().isBlank()
            && Settings.address().equals(PropertiesComponent.getInstance().getValue(key(project)));
    }

    @Override public ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public boolean isSelected(AnActionEvent event) { return enabled(event.getProject()); }

    @Override public void setSelected(AnActionEvent event,boolean on) {
        Project project=event.getProject();
        if (project==null || project.isDisposed()) return;
        if (on && Settings.address().isBlank()) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project,Settings.class);
            if (Settings.address().isBlank()) return;
        }
        var prefs=PropertiesComponent.getInstance();
        if (on) prefs.setValue(key(project),Settings.address());
        else prefs.unsetValue(key(project));
        AutoReader.refresh(project);
    }
}
