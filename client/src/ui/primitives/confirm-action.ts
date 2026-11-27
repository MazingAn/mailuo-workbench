import { ElMessageBox, type ElMessageBoxOptions } from 'element-plus'

export function confirmAction(message: string, title: string, options: ElMessageBoxOptions = {}) {
  return ElMessageBox.confirm(message, title, {
    confirmButtonText: '确认', cancelButtonText: '取消', modalClass: 'admin-dialog-overlay', ...options,
    customClass: ['admin-theme', 'admin-confirm', options.customClass].filter(Boolean).join(' '),
  })
}
