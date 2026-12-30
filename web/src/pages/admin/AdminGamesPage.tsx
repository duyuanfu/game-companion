import { useEffect, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Loader2, Pencil, Plus, Trash2 } from "lucide-react";
import { toast } from "sonner";
import {
  deleteAdminGame,
  getAdminGames,
  saveAdminGame,
  type GameCategorySavePayload
} from "@/api/admin";
import { keys } from "@/lib/keys";
import { showError } from "@/lib/errors";
import type { GameCategory } from "@/types/api";
import { PageHeader, EmptyState, ErrorState, LoadingSkeleton } from "@/components/common/Feedback";
import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";

interface FormState {
  id?: number;
  name: string;
  icon: string;
  sort: string;
  isActive: string;
}

const EMPTY_FORM: FormState = {
  name: "",
  icon: "",
  sort: "0",
  isActive: "1"
};

export function AdminGamesPage() {
  const queryClient = useQueryClient();
  const [editing, setEditing] = useState<GameCategory | null>(null);
  const [dialogOpen, setDialogOpen] = useState(false);
  const [form, setForm] = useState<FormState>(EMPTY_FORM);
  const [saving, setSaving] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<GameCategory | null>(null);
  const [deleting, setDeleting] = useState(false);

  const query = useQuery({
    queryKey: keys.adminGames,
    queryFn: getAdminGames
  });

  useEffect(() => {
    if (!dialogOpen) return;
    if (editing) {
      setForm({
        id: editing.id,
        name: editing.name || "",
        icon: editing.icon || "",
        sort: String(editing.sort ?? 0),
        isActive: String(editing.isActive ?? 1)
      });
    } else {
      setForm(EMPTY_FORM);
    }
  }, [dialogOpen, editing]);

  const openCreate = () => {
    setEditing(null);
    setDialogOpen(true);
  };

  const openEdit = (item: GameCategory) => {
    setEditing(item);
    setDialogOpen(true);
  };

  const handleSave = async () => {
    const name = form.name.trim();
    if (!name) {
      toast.error("请填写游戏名称");
      return;
    }
    const sort = Number(form.sort);
    if (!Number.isInteger(sort)) {
      toast.error("排序必须是整数");
      return;
    }
    const payload: GameCategorySavePayload = {
      id: form.id,
      name,
      icon: form.icon.trim(),
      sort,
      isActive: Number(form.isActive)
    };
    setSaving(true);
    try {
      await saveAdminGame(payload);
      toast.success(form.id ? "游戏已更新" : "游戏已新增");
      setDialogOpen(false);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: keys.adminGames }),
        queryClient.invalidateQueries({ queryKey: keys.games })
      ]);
    } catch (error) {
      showError(error);
    } finally {
      setSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!deleteTarget) return;
    setDeleting(true);
    try {
      await deleteAdminGame(deleteTarget.id);
      toast.success("游戏已删除");
      setDeleteTarget(null);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: keys.adminGames }),
        queryClient.invalidateQueries({ queryKey: keys.games })
      ]);
    } catch (error) {
      showError(error);
    } finally {
      setDeleting(false);
    }
  };

  return (
    <div>
      <PageHeader
        title="游戏配置"
        description="维护陪玩师技能可选的游戏列表，停用后不会出现在前台与技能选择中。"
        actions={
          <Button onClick={openCreate}>
            <Plus className="h-4 w-4" />
            新增游戏
          </Button>
        }
      />

      {query.isLoading ? (
        <LoadingSkeleton rows={4} />
      ) : query.isError ? (
        <ErrorState message={(query.error as Error)?.message} onRetry={() => void query.refetch()} />
      ) : (query.data ?? []).length === 0 ? (
        <EmptyState title="暂无游戏" description="点击右上角「新增游戏」添加第一个品类。" />
      ) : (
        <div className="space-y-3">
          {(query.data ?? []).map((item) => (
            <Card key={item.id}>
              <CardContent className="flex flex-col gap-3 p-4 sm:flex-row sm:items-center sm:justify-between">
                <div className="min-w-0 space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-medium">{item.name}</span>
                    <Badge variant={item.isActive === 0 ? "secondary" : "default"}>
                      {item.isActive === 0 ? "已停用" : "启用中"}
                    </Badge>
                    <span className="text-xs text-muted-foreground">排序 {item.sort ?? 0}</span>
                  </div>
                  <p className="truncate text-xs text-muted-foreground">{item.icon || "未设置图标"}</p>
                </div>
                <div className="flex shrink-0 gap-2">
                  <Button size="sm" variant="outline" onClick={() => openEdit(item)}>
                    <Pencil className="h-4 w-4" />
                    编辑
                  </Button>
                  <Button size="sm" variant="outline" onClick={() => setDeleteTarget(item)}>
                    <Trash2 className="h-4 w-4" />
                    删除
                  </Button>
                </div>
              </CardContent>
            </Card>
          ))}
        </div>
      )}

      <Dialog open={dialogOpen} onOpenChange={setDialogOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>{editing ? "编辑游戏" : "新增游戏"}</DialogTitle>
            <DialogDescription>游戏名称会展示在陪玩师技能选择与前台筛选中。</DialogDescription>
          </DialogHeader>
          <div className="space-y-4">
            <div className="space-y-2">
              <Label htmlFor="game-name">游戏名称</Label>
              <Input
                id="game-name"
                maxLength={64}
                value={form.name}
                onChange={(event) => setForm((prev) => ({ ...prev, name: event.target.value }))}
                placeholder="如：王者荣耀"
              />
            </div>
            <div className="space-y-2">
              <Label htmlFor="game-icon">图标地址（可选）</Label>
              <Input
                id="game-icon"
                maxLength={512}
                value={form.icon}
                onChange={(event) => setForm((prev) => ({ ...prev, icon: event.target.value }))}
                placeholder="如：https://.../icon.png 或 /static/game/xxx.png"
              />
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-2">
                <Label htmlFor="game-sort">排序（越大越靠前）</Label>
                <Input
                  id="game-sort"
                  type="number"
                  value={form.sort}
                  onChange={(event) => setForm((prev) => ({ ...prev, sort: event.target.value }))}
                />
              </div>
              <div className="space-y-2">
                <Label htmlFor="game-status">状态</Label>
                <Select
                  id="game-status"
                  value={form.isActive}
                  onChange={(event) => setForm((prev) => ({ ...prev, isActive: event.target.value }))}
                >
                  <option value="1">启用</option>
                  <option value="0">停用</option>
                </Select>
              </div>
            </div>
          </div>
          <DialogFooter>
            <Button variant="outline" disabled={saving} onClick={() => setDialogOpen(false)}>
              取消
            </Button>
            <Button disabled={saving} onClick={() => void handleSave()}>
              {saving ? <Loader2 className="h-4 w-4 animate-spin" /> : null}
              保存
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        onOpenChange={(open) => !open && setDeleteTarget(null)}
        title="确认删除该游戏？"
        description={
          deleteTarget
            ? `删除后「${deleteTarget.name}」将不再出现在游戏列表中；若已有陪玩师使用该游戏，请改为停用。`
            : undefined
        }
        confirmText="确认删除"
        variant="destructive"
        loading={deleting}
        onConfirm={() => void handleDelete()}
      />
    </div>
  );
}
