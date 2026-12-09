import { ElMessage } from 'element-plus'

/** 复制文本到剪贴板并给出轻提示。 */
export async function copyText(text: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制')
  } catch {
    ElMessage.error('复制失败')
  }
}
