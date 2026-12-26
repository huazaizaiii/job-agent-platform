const token=document.getElementById('token'),status=document.getElementById('status');
chrome.storage.local.get(['jobspaceToken','jobspaceBridgeStatus']).then(v=>{token.value=v.jobspaceToken||'';status.textContent=v.jobspaceBridgeStatus==='connected'?'通道已连接，官网查询是否可用以实际搜索为准。':'未连接';});
document.getElementById('save').onclick=async()=>{await chrome.storage.local.set({jobspaceToken:token.value.trim()});status.textContent='已保存，正在连接本机通道。';};

document.getElementById('reload').onclick=()=>chrome.runtime.reload();

const resume=document.getElementById('resume');
chrome.storage.local.get(['bossPause']).then(({bossPause})=>{
  resume.hidden=!bossPause;
  if(bossPause)status.textContent='访问已暂停。请先在官网确认可以正常使用。';
});
resume.onclick=async()=>{
  await chrome.storage.local.remove('bossPause');
  resume.hidden=true;
  status.textContent='暂停已解除，主动操作仍至少间隔 1 秒。请回工作台手动继续。';
};
