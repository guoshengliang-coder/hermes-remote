import { useEffect, useState } from "preact/hooks";
import type { AccountDevice } from "../api/gateway";
import { importCandidates, loadPins, pinRoot, pinToken } from "../app/pins";
import { isListable } from "../app/sources";
import { explicitProfile } from "../app/profile";
import { useApp } from "../app/store";
import type { SessionListItem } from "../hermes/types";
import { Sheet, SheetAction } from "./Sheet";

interface Props {
  device: AccountDevice;
  rows: SessionListItem[];
  apply: (rows: SessionListItem[], selected: Set<string>) => void;
}

export function LegacyPinImport({ rows, device, apply }: Props) {
  const { t } = useApp();
  const candidates = importCandidates(rows.filter(isListable), loadPins(device.deviceId));
  const choices = candidates.filter(s => !s.pinned);
  const signature = JSON.stringify(candidates.map(s => [pinToken(s), pinRoot(s), s.title, s.pinned]));
  const [selection, setSelection] = useState({ signature, tokens: new Set<string>() });
  const tokens = selection.signature === signature ? selection.tokens : new Set<string>();
  const skip = () => apply(candidates, new Set());
  useEffect(() => {
    if (candidates.length && !choices.length) skip();
  }, [signature]);
  if (!choices.length) return null;
  return (
    <Sheet className="pin-import" title={t("导入本机置顶", "Import local pins")} closeLabel={t("跳过", "Skip")} onClose={skip}>
      <p>{device.desktopDisplayName || device.deviceId}</p>
      <p>{t("请核对角色和会话。选中后将为这台 Mac 的所有使用者置顶，未选项将跳过。",
        "Check each profile and chat. Pins are shared with everyone using this Mac. Unselected chats will be skipped.")}</p>
      {choices.map(row => {
        const key = pinToken(row);
        return <label class="sheet-action role-option" key={key}>
          <input type="checkbox" checked={tokens.has(key)} onChange={e => {
            const next = new Set(tokens);
            if (e.currentTarget.checked) next.add(key); else next.delete(key);
            setSelection({ signature, tokens: next });
          }} />
          <span class="sheet-action-label">{explicitProfile(row)} · {row.title || row.id}</span>
        </label>;
      })}
      <SheetAction label={t("导入所选", "Import selected")} disabled={!tokens.size} onClick={() => apply(candidates, tokens)} />
      <SheetAction label={t("跳过", "Skip")} onClick={skip} />
    </Sheet>
  );
}
