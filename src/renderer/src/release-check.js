import { reactive } from 'vue';
import { Api } from './api';
import { toast } from './ui';

export const release = reactive({ busy: false, message: '', url: '' });

export async function checkRelease(manual) {
  if (release.busy) return;
  release.busy = true;
  try {
    const data = await Api.app.updates(manual);
    if (!data) return;
    release.message = data.available ? '发现新版 ' + data.latest : '当前已是最新正式版';
    release.url = data.available ? data.url : '';
    if (data.available && !manual) toast(release.message + '，可在设置中查看', 'info', 8000);
  } catch (error) {
    release.message = error.message;
    if (manual) toast(error.message, 'err');
  } finally {
    release.busy = false;
  }
}
