import { Modal } from "../../shared/Modal";
import { Icon } from "../../shared/Icon";
import type { ResumeModel } from "./useResume";
export function ResumeSelect({ model }: { model: ResumeModel }) {
  return (
    <label className="select-with-icon">
      <Icon name="resume" size={17} />
      <select
        aria-label="选择用于匹配的简历"
        disabled={model.uploading}
        value={model.selected?.id ?? ""}
        onChange={(e) => model.choose(e.target.value)}
      >
        <option value="">选择匹配简历</option>
        {(model.draft || model.selected?.id === "edited") && (
          <option value="edited">本次编辑</option>
        )}
        {model.resumes.map((item) => (
          <option key={item.id} value={item.id}>
            {item.name}
          </option>
        ))}
      </select>
    </label>
  );
}
export function ResumeDialog({
  model: m,
  close,
}: {
  model: ResumeModel;
  close: () => void;
}) {
  return (
    <Modal title="我的简历" close={close} className="resume-dialog">
      <div className="modal-body">
        <label className="upload-zone">
          <Icon name="upload" size={24} />
          <strong>{m.uploading ? "正在保存…" : "上传简历文件"}</strong>
          <small>PDF、DOCX 或 TXT · 最大 5 MB</small>
          <input
            type="file"
            aria-label="上传简历文件"
            accept=".pdf,.docx,.txt"
            disabled={m.uploading}
            onChange={(e) => {
              const f = e.target.files?.[0];
              if (f) void m.upload(f);
              e.target.value = "";
            }}
          />
        </label>
        <ResumeSelect model={m} />
        <label>
          简历内容
          <textarea
            placeholder="粘贴或编辑简历，至少 20 个字"
            rows={8}
            maxLength={20000}
            value={m.selected?.text ?? ""}
            onChange={(e) => m.edit(e.target.value)}
          />
        </label>
        <p className="caption">
          上传的文件保存在本机。手动编辑仅用于本次会话。
        </p>
        <label className="check">
          <input
            type="checkbox"
            checked={m.useLlm}
            onChange={(e) => m.setUseLlm(e.target.checked)}
          />
          启用 AI 匹配分析
        </label>
        <p className="caption">
          启用后，支持模型分析的搜索会将简历和前两个岗位描述发送至已配置的模型服务。未配置时使用规则匹配。
        </p>
        {m.error && (
          <div className="alert error" role="alert">
            {m.error}
          </div>
        )}
      </div>
      <div className="modal-footer">
        <small>{m.selected?.text.length ?? 0} / 20000 字</small>
        <button
          className="primary"
          onClick={close}
          disabled={m.uploading || (!!m.selected && !m.valid)}
        >
          完成
        </button>
      </div>
    </Modal>
  );
}
