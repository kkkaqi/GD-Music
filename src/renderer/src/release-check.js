import { reactive } from 'vue';
import { Api } from './api';
import { showTopToast, toast } from './ui';

export const release = reactive({ busy: false, message: '', url: '' });

export async function checkRelease(manual) {
  if (release.busy) return;
  release.busy = true;
  try {
    const data = await Api.app.updates(manual);
    if (!data && !manual) return;
    if (!data) throw Error('未获取到版本信息，请稍后重试');
    const { current, latest, available } = data;
    const message = available ? '发现新版本 v' + latest :
      current === latest ? '已是最新版本' : '暂无新版本';
    release.message = !available && current !== latest ? message + '，最新正式版为 v' + latest : message;
    release.url = available ? data.url : '';
    if (manual) showTopToast(message, available ? 'info' : 'ok');
    else if (available) toast(message + '，可在设置中查看', 'info', 8000);
  } catch (error) {
    release.url = '';
    release.message = error.message || '检查更新失败，请稍后再试';
    if (manual) showTopToast(release.message, 'err');
  } finally {
    release.busy = false;
  }
}

export async function openRelease() {
  if (!release.url) return;
  try {
    const result = await Api.app.openExternal(release.url);
    if (!result?.ok) throw Error(result?.error || '无法打开发行页面');
  } catch (error) {
    toast(error.message, 'err');
  }
}
