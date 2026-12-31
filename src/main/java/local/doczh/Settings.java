package local.doczh;

import com.intellij.credentialStore.CredentialAttributes;
import com.intellij.ide.passwordSafe.PasswordSafe;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.options.*;
import com.intellij.openapi.progress.ProgressManager;
import javax.swing.*;
import java.awt.*;
import java.util.concurrent.atomic.AtomicReference;

/** IDEA 应用级配置。普通设置仅包含地址和模型，密钥通过 Password Safe 分地址保存。 */
public final class Settings implements Configurable {
    private static final String BASE="local.doczh.base", MODEL="local.doczh.model";
    // EDT 写入；奇数表示配置正在保存（包括后台密钥更新），偶数表示已提交。
    private static volatile long revision;
    final JTextField base=new JTextField(40), model=new JTextField(28);
    final JPasswordField key=new JPasswordField(32);
    final JCheckBox clear=new JCheckBox("清除当前地址保存的密钥");
    private final JLabel status=new JLabel(" ");

    private static String read(String name) { return PropertiesComponent.getInstance().getValue(name,""); }
    private static CredentialAttributes credentials(String address) {
        return new CredentialAttributes("DocZh "+Endpoint.address(address),"DocZh");
    }
    static String address() { return read(BASE); }

    // 在 EDT 捕获地址、模型和版本；Password Safe 仍然只在后台读取。
    static Request request() {
        return new Request(address(),read(MODEL),revision);
    }

    record Request(String address,String model,long revision) {
        boolean current() {
            return (revision & 1)==0 && revision==Settings.revision;
        }

        Endpoint load() {
            if (!current()) throw new IllegalArgumentException("接口配置已变更");
            String secret=PasswordSafe.getInstance().getPassword(credentials(address));
            // 密钥读取可能阻塞；保存配置期间或保存后不得混用不同版本。
            if (!current()) throw new IllegalArgumentException("接口配置已变更");
            return new Endpoint(address,model,secret);
        }
    }

    @Override public String getDisplayName() { return "注译 (DocZh)"; }
    @Override public JComponent createComponent() {
        var panel = new JPanel(new GridLayout(0,1,0,5));
        panel.add(new JLabel("OpenAI 兼容接口 · Chat Completions"));
        panel.add(new JLabel("Base URL（例如 https://api.openai.com/v1，也可填写完整接口路径）"));
        panel.add(base);
        panel.add(new JLabel("模型 ID"));
        panel.add(model);
        panel.add(new JLabel("API Key（留空沿用当前地址的密钥，无鉴权服务可留空）"));
        panel.add(key);
        panel.add(clear);
        panel.add(new JLabel("翻译时会将所选 JavaDoc 的待译内容发送至该地址，请确认允许外发。"));
        var test=new JButton("测试连接（仅发送示例句）");
        test.addActionListener(e -> {
            try { run(true); status.setText("连接成功，已收到中文译文"); }
            catch (ConfigurationException error) { status.setText(error.getMessage()); }
        });
        // 改地址即清空尚未提交的密钥，测试结果也只对当前输入有效。
        base.getDocument().addDocumentListener(new com.intellij.ui.DocumentAdapter() {
            @Override protected void textChanged(javax.swing.event.DocumentEvent event) {
                key.setText(""); clear.setSelected(false); status.setText(" ");
            }
        });
        var changed=new com.intellij.ui.DocumentAdapter() {
            @Override protected void textChanged(javax.swing.event.DocumentEvent event) { status.setText(" "); }
        };
        key.getDocument().addDocumentListener(changed);
        model.getDocument().addDocumentListener(changed);
        clear.addActionListener(e -> status.setText(" "));
        panel.add(test);
        panel.add(status);
        var links=new JPanel(new FlowLayout(FlowLayout.LEADING,0,0));
        for (String[] item : new String[][]{{"使用说明",""},{"版本更新","/releases"},{"问题反馈","/issues"}}) {
            var button=new JButton(item[0]);
            button.addActionListener(e -> com.intellij.ide.BrowserUtil.browse("https://github.com/wangtonghe/DocZh"+item[1]));
            links.add(button);
        }
        panel.add(links);
        JPanel outer=new JPanel(new BorderLayout());
        outer.add(panel,BorderLayout.NORTH);
        return outer;
    }

    @Override public boolean isModified() {
        return !base.getText().strip().equals(read(BASE)) || !model.getText().strip().equals(read(MODEL))
            || key.getDocument().getLength()>0 || clear.isSelected();
    }
    @Override public void reset() {
        base.setText(read(BASE)); model.setText(read(MODEL)); key.setText(""); clear.setSelected(false); status.setText(" ");
    }
    @Override public void apply() throws ConfigurationException {
        revision++;
        try {
            run(false);
            reset();
        } finally {
            revision++;
            // 保存成功或失败，都让自动会话重新捕获已提交配置。
            AutoReader.refresh(null);
        }
    }

    private void run(boolean test) throws ConfigurationException {
        String url=base.getText().strip(), id=model.getText().strip(), secret=new String(key.getPassword()).strip();
        boolean erase=clear.isSelected();
        if (erase && !secret.isEmpty()) throw new ConfigurationException("请勿同时输入和清除密钥");
        var error=new AtomicReference<String>();
        // 密钥库可能触发系统解锁，网络和密钥操作均放到后台执行。
        ProgressManager.getInstance().runProcessWithProgressSynchronously((Runnable)() -> {
            try {
                var attr=credentials(url);
                var store=PasswordSafe.getInstance();
                var endpoint=new Endpoint(url,id, test && !erase && secret.isEmpty() ? store.getPassword(attr) : secret);
                if (test) {
                    new Translator(endpoint).translate("/** Returns the number of elements in this list. */");
                } else if (erase || !secret.isEmpty()) store.setPassword(attr,erase ? null : secret);
            } catch (IllegalArgumentException ex) { error.set(ex.getMessage()); }
              catch (Exception ex) { error.set("请检查密钥库、网络和服务连接"); }
        },test?"测试注译接口":"保存注译设置",false,null);
        if (error.get()!=null) throw new ConfigurationException(error.get());
        if (!test) {
            var props=PropertiesComponent.getInstance();
            props.setValue(MODEL,id); props.setValue(BASE,url);
        }
    }
}
