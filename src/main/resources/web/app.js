'use strict';

const $ = id => document.getElementById(id);
const pages = {
  home:['▦','Tổng quan'], receive:['⇩','Nhập kho'], stock:['▤','Tồn kho'],
  sale:['▣','Bán hàng'], debt:['◈','Công nợ'], request:['↗','Yêu cầu thanh toán'],
  review:['✓','Duyệt thanh toán'], audit:['◷','Lịch sử & tác vụ']
};
const fmt = new Intl.NumberFormat('vi-VN');
const money = value => value == null ? '—' : fmt.format(value)+' ₫';
const esc = value => String(value??'').replace(/[&<>"']/g,c=>({
  '&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'
}[c]));
const sum = (values, select) => values.reduce((total,value)=>total+select(value),0);
const option = (value,label) => '<option value="'+esc(value)+'">'+esc(label)+'</option>';
const field = (label,control) => '<label>'+label+control+'</label>';
const panel = (title,body,extra='') => '<section class="panel"><div class="row"><h2>'+title+'</h2>'+extra+'</div>'+body+'</section>';
const heading = (title,desc) => '<div class="heading"><h1>'+title+'</h1><p>'+desc+'</p></div>';
const button = (id,label,style='') => '<button type="button" id="'+id+'" class="'+style+'">'+label+'</button>';
const link = (page,label) => '<button type="button" data-page="'+page+'">'+label+'</button>';
const action = (key,id,label) => '<button type="button" data-'+key+'="'+id+'">'+label+'</button>';
const badge = (text,tone='') => '<span class="badge '+tone+'">'+text+'</span>';
const displayTime = t => esc(t || '—');
const staffName = id => {
  const staff=data.staff.find(s=>s.staff_id===id);
  return staff ? esc(staff.staff_code+' · '+staff.full_name) : '#'+id;
};
const item = id => data.products.find(p=>p.product_id===Number(id));
const itemName = id => esc(item(id)?.product_name || '#'+id);
const activeStaff = () => accounts.filter(a=>a.role_id===1);
const accountOptions = () => activeStaff().map(a=>option(a.staff_id,a.staff_code+' · '+a.full_name)).join('');
const financial = () => data.user.role_id===2;
let data, accounts=[], accountId=0, page='home', draft=[], noticeTimer, generation=0;

async function api(path,body){
  const response=await fetch('/api/'+path,{
    headers:{'X-Staff-Id':String(accountId),...(body?{'Content-Type':'application/json'}:{})},
    method:body?'POST':'GET',
    ...(body?{body:JSON.stringify(body)}:{})
  });
  if(!response.ok)throw Error((await response.json()).error);
  return response.headers.get('content-type').startsWith('application/json')?response.json():response.blob();
}

function notify(message){
  $('toast').textContent=message;
  $('toast').classList.add('show');
  clearTimeout(noticeTimer);
  noticeTimer=setTimeout(()=>$('toast').classList.remove('show'),5000);
}

function task(fn){
  return async event=>{
    event?.preventDefault();
    try{await fn(event);}catch(error){notify(error.message);}
  };
}

function submit(id, handler){
  $(id).onsubmit=task(async event=>{
    const form=event.target;
    if(form.dataset.busy)return;
    form.dataset.busy='1';
    const buttons=[...form.querySelectorAll('button[type="submit"],button:not([type])')];
    buttons.forEach(b=>{b.disabled=true;});
    $('role').disabled=true;
    try{await handler(event);}
    finally{
      delete form.dataset.busy;
      buttons.forEach(b=>{b.disabled=false;});
      $('role').disabled=false;
    }
  });
}

async function refresh(){
  const version=++generation;
  const state=await api('state');
  if(version!==generation)return;
  data=state;
  render();
}

function table(headers,body){
  if(!body.length)return '<p class="empty">Chưa có dữ liệu.</p>';
  return '<div class="scroll"><table><thead><tr>'+
    headers.map(x=>'<th scope="col">'+x+'</th>').join('')+'</tr></thead><tbody>'+
    body.map(r=>'<tr>'+r.map(c=>'<td>'+c+'</td>').join('')+'</tr>').join('')+
    '</tbody></table></div>';
}

function requestStatus(r){
  if(r.processed_at)return badge('Đã thanh toán','ok');
  return {0:badge('Nháp'),1:badge('Chờ duyệt','warn'),2:badge('Đã duyệt · Chờ xử lý'),
    3:badge('Từ chối','bad')}[r.status] || '—';
}

function requestTable(records){
  return table(['Mã yêu cầu','Nhân viên','Tổng nộp','Trạng thái',''],
    records.map(r=>[esc(r.code),staffName(r.owner_id),money(r.transfer_amount),
      requestStatus(r),action('request',r.request_id,'Xem')]));
}

function salesTable(records){
  return table(['Mã bán','Nhân viên','Mặt hàng','Khách hàng','Tổng tiền','Trạng thái','Thời điểm'],
    records.map(s=>[esc(s.code),staffName(s.owner_id),esc(s.products||'—'),esc(s.customer_name||'—')+(s.customer_address?'<br><small>'+esc(s.customer_address)+'</small>':''),
      money(s.amount),s.status===1?badge('Thành công','ok'):badge('Thất bại','bad'),displayTime(s.created_at)]));
}

function dashboard(){
  const metrics=[['₫','Doanh số đã ghi nhận',money(data.sales_total)],
    ['◈','Công nợ còn lại',money(sum(data.staff,s=>s.balance))],
    ['◷','Yêu cầu chờ duyệt',data.pending_count],
    ['▣','Nhân viên bị khóa bán',data.staff.filter(s=>s.can_sell===0).length]];
  const limits=data.staff.map(s=>{
    const pct=s.limit_amount>0?Math.min(100,100*s.balance/s.limit_amount):s.balance>0?100:0;
    return '<div class="row"><b>'+staffName(s.staff_id)+'</b>'+
      (s.can_sell?badge('Được bán','ok'):badge('Đang khóa','bad'))+'</div><small>'+
      money(s.balance)+' / '+(s.limit_amount==null?'Chưa có hạn mức':money(s.limit_amount))+
      '</small><div class="bar '+(s.limit_amount!=null&&s.balance>s.limit_amount?'over':'')+
      '"><span style="width:'+pct+'%"></span></div>';
  }).join('');
  return '<section class="hero"><div><h1>Quản lý bán hàng và công nợ</h1>'+
    '<p>Theo dõi giao dịch, tồn kho và thanh toán công nợ nhân viên.</p></div>'+
    (financial()?link('receive','+ Tạo phiếu nhập'):link('sale','+ Tạo giao dịch bán'))+
    '</section><div class="stats">'+metrics.map(([icon,label,value])=>
      '<div class="card"><span class="tileicon">'+icon+'</span><span class="muted">'+label+
      '</span><b>'+value+'</b></div>').join('')+'</div><div class="split">'+
    panel('Giao dịch gần đây',salesTable(data.sales.slice(0,5)),link('debt','Xem công nợ'))+
    panel('Hạn mức công nợ',limits||'<p class="empty">Chưa có nhân viên.</p>')+
    '</div>'+panel('Yêu cầu thanh toán gần đây',requestTable(data.requests.slice(0,5)));
}

function receipt(){
  return heading('Nhập kho','Chọn kho theo nhân viên nhận hàng. Một phiếu có thể gồm nhiều mặt hàng.')+
    panel('Phiếu nhập mới','<div class="fields">'+field('Kho nhập / Nhân viên nhận',
      '<select id="owner" required><option value="">Chọn kho nhận</option>'+accountOptions()+'</select>')+
      field('Ghi chú','<input id="note" maxlength="500">')+'</div>'+
      '<form id="add-line"><div class="fields">'+field('Loại sản phẩm',
        '<select id="kind">'+['SIM','CARD','KIT','MODEM'].map(t=>option(t,t)).join('')+'</select>')+
      field('Mặt hàng','<select id="product" required></select>')+
      field('Số lượng','<input type="number" id="qty" min="1" max="10000" value="1" required>')+
      field('Đơn giá nhập (₫)','<input type="number" id="price" min="0" max="1000000000" required>')+
      serialInputs()+
      '</div><button>+ Thêm vào phiếu</button></form><div id="draft"></div>')+
    panel('Phiếu nhập đã lưu',table(['Mã phiếu','Kho nhập','Tổng tiền','Ngày nhập',''],
      data.receipts.map(r=>[esc(r.code),staffName(r.owner_id),money(r.amount),
        displayTime(r.created_at),action('receipt',r.receipt_id,'Xem')])));
}

// Gom serial liên tiếp (cùng tiền tố, cùng độ dài phần số) thành dải {from,to,count,list}.
function serialSpans(serials){
  const items=serials.map(s=>{const m=/^(.*?)(\d+)$/.exec(s);return m?{s,p:m[1],d:m[2],n:BigInt(m[2])}:{s,p:s,d:null,n:0n};})
    .sort((x,y)=>x.p<y.p?-1:x.p>y.p?1:(x.d?x.d.length:0)-(y.d?y.d.length:0)||(x.n<y.n?-1:x.n>y.n?1:0));
  const out=[];let cur=null,prev=null;
  for(const it of items){
    if(prev&&it.d&&prev.d&&it.p===prev.p&&it.d.length===prev.d.length&&it.n===prev.n+1n){cur.to=it.s;cur.list.push(it.s);}
    else{cur={from:it.s,to:it.s,list:[it.s]};out.push(cur);}
    prev=it;
  }
  return out.map(x=>({from:x.from,to:x.to,count:x.list.length,list:x.list}));
}

function spans(serials){
  return serialSpans(serials).map(x=>x.from===x.to?x.from:x.from+' – '+x.to);
}

// Bung dải "từ serial → đến serial" thành danh sách serial đơn lẻ.
function expandRange(from,to){
  const a=/^(.*?)(\d+)$/.exec(from),b=/^(.*?)(\d+)$/.exec(to);
  if(!a||!b||a[1]!==b[1]||a[2].length!==b[2].length)throw Error('Dải serial phải cùng tiền tố và cùng độ dài phần số.');
  const start=BigInt(a[2]),end=BigInt(b[2]);
  if(end<start)throw Error('"Đến serial" phải lớn hơn hoặc bằng "Từ serial".');
  if(end-start>=10000n)throw Error('Một dải tối đa 10.000 serial.');
  const out=[];
  for(let n=start;n<=end;n++)out.push(a[1]+String(n).padStart(a[2].length,'0'));
  return out;
}

// Khối nhập serial dùng chung cho nhập kho và bán hàng.
function serialInputs(){
  return field('Cách nhập serial','<select id="serial-mode"><option value="single">Đơn lẻ</option><option value="range">Theo dải (từ serial → đến serial)</option></select>')+
    '<label class="full" id="serial-single">Serial (mỗi serial một dòng)<textarea id="serial" rows="2" placeholder="Dán mỗi serial một dòng"></textarea></label>'+
    '<div class="full" id="serial-range" hidden><div style="display:flex;gap:12px">'+
      '<label style="flex:1">Từ serial<input id="serial-from" maxlength="60" placeholder="Ví dụ 8984001000"></label>'+
      '<label style="flex:1">Đến serial<input id="serial-to" maxlength="60" placeholder="Ví dụ 8984001099"></label>'+
    '</div></div>'+
    '<p class="full" id="serial-count" style="margin:0;font-weight:600"></p>';
}

// Gắn xử lý cho khối serialInputs. onChange(list) có thể trả {text,bad} để thêm ghi chú vào dòng đếm.
function bindSerialInputs(onChange){
  const current=()=>{
    if($('serial-mode').value==='range'){
      const from=$('serial-from').value.trim(),to=$('serial-to').value.trim();
      return from||to?expandRange(from,to):[];
    }
    return $('serial').value.trim().split(/\s+/).filter(Boolean);
  };
  const refresh=()=>{
    const range=$('serial-mode').value==='range';
    $('serial-single').hidden=range;
    $('serial-range').hidden=!range;
    const out=$('serial-count');
    out.style.color='';
    try{
      const list=current();
      if(!list.length){out.textContent='';if(onChange)onChange(list);return;}
      const extra=onChange?onChange(list):null;
      out.textContent='Số lượng serial: '+list.length.toLocaleString('vi-VN')+
        (list.length<=3?' ('+list.join(', ')+')':' ('+list[0]+' … '+list[list.length-1]+')')+
        (extra&&extra.text?' · '+extra.text:'');
      if(extra&&extra.bad)out.style.color='#b42318';
    }catch(e){
      out.style.color='#b42318';
      out.textContent=e.message;
    }
  };
  ['serial','serial-from','serial-to'].forEach(id=>$(id).addEventListener('input',refresh));
  $('serial-mode').addEventListener('change',refresh);
  return {current,refresh,clear(){$('serial').value='';$('serial-from').value='';$('serial-to').value='';refresh();}};
}

// Sao chép vào clipboard, có phương án dự phòng khi trình duyệt chặn.
const copyStore=[];
const copyBtn=(label,text)=>{copyStore.push(text);return '<button type="button" data-copy="'+(copyStore.length-1)+'">'+label+'</button>';};
async function copyText(text){
  try{
    await navigator.clipboard.writeText(text);
  }catch{
    const t=document.createElement('textarea');
    t.value=text;t.style.position='fixed';t.style.opacity='0';
    (document.querySelector('dialog[open]')||document.body).appendChild(t);
    t.select();
    const ok=document.execCommand('copy');
    t.remove();
    if(!ok)throw Error('Trình duyệt không cho sao chép tự động.');
  }
}

// Cửa sổ xem serial của một kho theo dải, có nút sao chép.
async function showSerials(owner,product){
  const rows=await api('serials?owner='+owner+'&product='+product);
  copyStore.length=0;
  const inStock=rows.filter(r=>r.status===1).map(r=>r.serial_no);
  const sold=rows.filter(r=>r.status!==1).map(r=>r.serial_no);
  const block=(title,list,tone)=>{
    const sp=serialSpans(list);
    const head='<div class="row" style="margin-top:14px"><h3>'+badge(title,tone)+' '+list.length.toLocaleString('vi-VN')+' serial</h3></div>';
    if(!sp.length)return head+'<p class="empty">Không có serial.</p>';
    // Mỗi serial một nút sao chép; với dải thì sao chép "từ" và "đến" riêng.
    return head+table(['Từ serial','Đến serial','Số lượng'],sp.map(x=>[
      esc(x.from)+' '+copyBtn('Sao chép',x.from),
      esc(x.to)+' '+copyBtn('Sao chép',x.to),
      x.count.toLocaleString('vi-VN')]));
  };
  modal('Serial · '+itemName(product),block('Trong kho',inStock,'ok')+block('Đã bán',sold,''));
}

function drawDraft(){
  $('draft').innerHTML='<div style="margin-top:15px">'+table(['Mặt hàng','SL','Đơn giá','Thành tiền','Serial',''],
    draft.map((l,i)=>[itemName(l.product_id),l.quantity,money(l.unit_price),
      money(l.quantity*l.unit_price),l.serials.length?'<div class="serial-list">'+esc(spans(l.serials).join(', '))+
        ' <b>('+l.serials.length+' serial)</b></div>':'—',action('remove',i,'Xóa')]))+
    '</div><div class="actions">'+button('save-receipt','Lưu phiếu nhập','primary')+
    '<b>Tổng tiền '+money(sum(draft,x=>x.quantity*x.unit_price))+'</b></div>';
  $('save-receipt').disabled=!draft.length;
  $('save-receipt').onclick=task(async ()=>{
    if(!$('owner').value)throw Error('Vui lòng chọn kho nhập.');
    const accepted=await confirmDialog('Xác nhận lưu phiếu nhập',
      '<p>Kho nhận: <b>'+staffName(+$('owner').value)+'</b></p>'+
      table(['Mặt hàng','SL','Đơn giá','Serial'],draft.map(l=>[itemName(l.product_id),l.quantity,money(l.unit_price),
        l.serials.length?esc(spans(l.serials).join(', '))+' ('+l.serials.length+')':'—']))+
      '<p><b>Tổng tiền '+money(sum(draft,x=>x.quantity*x.unit_price))+'</b></p>','Lưu phiếu nhập');
    if(!accepted)return;
    $('save-receipt').disabled=true;
    $('role').disabled=true;
    try{
      const result=await api('receipts',{owner_id:+$('owner').value,note:$('note').value,lines:draft});
      draft=[];
      notify('Đã lưu phiếu nhập '+result.code);
      await refresh();
    }finally{
      $('role').disabled=false;
      if($('save-receipt'))$('save-receipt').disabled=!draft.length;
    }
  });
}

function bindReceipt(){
  // Nhập serial: tự điền ô Số lượng theo số serial.
  const serialUi=bindSerialInputs(list=>{if(list.length&&list.length<=10000)$('qty').value=list.length;});
  const update=()=>{
    const p=item($('product').value);
    $('price').value=p?.list_price ?? '';
    $('serial').placeholder=p?.product_type==='SIM'?'Bắt buộc, mỗi serial một dòng':'Tùy chọn, mỗi serial một dòng';
  };
  const fill=()=>{
    $('product').innerHTML='<option value="">Chọn mặt hàng</option>'+data.products
      .filter(p=>p.is_active&&p.product_type===$('kind').value)
      .map(p=>option(p.product_id,p.product_code+' · '+p.product_name)).join('');
    update();
  };
  $('kind').onchange=fill;$('product').onchange=update;fill();drawDraft();serialUi.refresh();
  submit('add-line',()=>{
    const p=item($('product').value), quantity=+$('qty').value;
    const serials=serialUi.current();
    if(p.product_type==='SIM'&&!serials.length)throw Error('SIM bắt buộc nhập serial.');
    if(serials.length&&serials.length!==quantity)throw Error('Số serial ('+serials.length+') phải bằng số lượng ('+quantity+').');
    const existing=new Set(draft.flatMap(l=>l.serials));
    for(const s of serials){
      if(!/^[A-Za-z0-9-]{1,60}$/.test(s)||existing.has(s))throw Error('Serial trùng hoặc không hợp lệ.');
      existing.add(s);
    }
    draft.push({product_id:p.product_id,quantity,unit_price:+$('price').value,serials});
    serialUi.clear();drawDraft();
  });
}

function stock(){
  return heading('Tồn kho','Tra cứu số lượng và serial theo kho.')+panel('Danh mục tồn kho',
    '<div class="fields">'+(financial()?field('Kho','<select id="stock-owner"><option value="">Tất cả</option>'+accountOptions()+'</select>'):'')+
    field('Tìm theo mã hoặc tên','<input id="stock-query" placeholder="Ví dụ SIM4G">')+'</div><div id="stock-list"></div>');
}

function drawStock(){
  const q=$('stock-query').value.trim().toLocaleLowerCase('vi');
  const owner=Number($('stock-owner')?.value||0);
  $('stock-list').innerHTML=table(['Kho','Mã SP','Mặt hàng','Loại','Số tồn','Serial'],
    data.stock.filter(s=>{
      const p=item(s.product_id);
      return (!owner||s.owner_id===owner)&&(p.product_code+' '+p.product_name).toLocaleLowerCase('vi').includes(q);
    }).map(s=>{
      const p=item(s.product_id);
      return [staffName(s.owner_id),esc(p.product_code),esc(p.product_name),esc(p.product_type),s.quantity,
        action('serial',s.owner_id+'/'+s.product_id,'Xem')];
    }));
}

function sale(){
  const available=data.stock.filter(s=>s.quantity>0&&item(s.product_id)?.is_active);
  const view=!data.user.can_sell?'<p class="note">Quyền bán của bạn đang bị khóa.</p>'+link('request','Tạo yêu cầu thanh toán'):
    !available.length?'<p class="empty">Kho chưa có hàng khả dụng.</p>':
    '<form id="sale-form"><div class="fields">'+field('Mặt hàng','<select id="product">'+available.map(s=>{
      const p=item(s.product_id);return option(p.product_id,p.product_name+' · tồn '+s.quantity);
    }).join('')+'</select>')+field('Số lượng','<input type="number" min="1" id="qty" value="1" required>')+
    field('Đơn giá bán (₫)','<input type="number" min="1" max="1000000000" id="price" required>')+
    field('Tên khách hàng','<input id="customer" maxlength="150" placeholder="Khách lẻ">')+
    field('Số điện thoại','<input id="phone" maxlength="20" type="tel">')+
    '<label class="full">Địa chỉ khách hàng<input id="address" maxlength="300" placeholder="Số nhà, đường, phường/xã, quận/huyện, tỉnh/thành"></label>'+
    '<div class="full actions"><button type="button" id="view-serial">Xem serial trong kho</button>'+
      '<span id="serial-hint" class="note"></span></div>'+
    '<div class="full" id="serial-box" hidden><div class="fields">'+serialInputs()+'</div></div>'+
    '</div><div class="actions">'+
    '<button class="primary" id="sell-button">Ghi nhận bán hàng</button><b id="sale-total"></b></div></form>';
  return heading('Bán hàng','Lập giao dịch và xuất hàng từ kho của bạn.')+
    panel('Giao dịch mới',view)+panel('Lịch sử bán hàng',salesTable(data.sales));
}

function bindSale(){
  const form=$('sale-form');
  let version=0;
  let available=new Set(),tracked=false;
  const total=()=>{$('sale-total').textContent='Thành tiền '+money(+$('qty').value*+$('price').value);};
  // Nhập serial: tự điền số lượng và cảnh báo serial không có trong kho.
  const serialUi=bindSerialInputs(list=>{
    if(list.length&&list.length<=10000){$('qty').value=list.length;total();}
    const missing=list.filter(s=>!available.has(s));
    return missing.length?{text:missing.length+' serial không có trong kho',bad:true}:{text:'đều có trong kho'};
  });
  const update=task(async ()=>{
    const stamp=++version,p=item($('product').value);
    $('qty').max=data.stock.find(s=>s.product_id===p.product_id).quantity;
    $('price').value=p.list_price;total();
    available=new Set();tracked=false;
    $('serial-box').hidden=true;
    $('sell-button').disabled=true;
    serialUi.clear();
    const records=await api('serials?owner='+accountId+'&product='+p.product_id);
    if($('sale-form')!==form||stamp!==version)return;
    available=new Set(records.filter(s=>s.status===1).map(s=>s.serial_no));
    tracked=p.product_type==='SIM'||available.size>0;
    $('serial-box').hidden=!tracked;
    $('serial-hint').textContent=tracked
      ?'Nhập serial cần bán, số serial phải bằng số lượng. Trong kho còn '+available.size.toLocaleString('vi-VN')+' serial.'
      :'Mặt hàng này không dùng serial.';
    $('sell-button').disabled=p.product_type==='SIM'&&!available.size;
  });
  $('view-serial').onclick=task(()=>showSerials(accountId,+$('product').value));
  $('product').onchange=update;$('qty').oninput=total;$('price').oninput=total;update();
  submit('sale-form',async ()=>{
    const list=serialUi.current(),quantity=+$('qty').value;
    if(!tracked&&list.length)throw Error('Mặt hàng này không dùng serial.');
    if(tracked){
      if(list.length!==quantity)throw Error('Số serial ('+list.length+') phải bằng số lượng ('+quantity+').');
      if(new Set(list).size!==list.length)throw Error('Serial bị trùng.');
      const missing=list.filter(s=>!available.has(s));
      if(missing.length)throw Error('Serial không có trong kho: '+missing.slice(0,5).join(', ')+(missing.length>5?'…':''));
    }
    const accepted=await confirmDialog('Xác nhận bán hàng',
      '<p>Mặt hàng: <b>'+itemName(+$('product').value)+'</b></p>'+
      '<p>Số lượng: <b>'+quantity.toLocaleString('vi-VN')+'</b> · Đơn giá: <b>'+money(+$('price').value)+'</b></p>'+
      '<p>Khách hàng: <b>'+esc($('customer').value.trim()||'Khách lẻ')+'</b>'+
        ($('phone').value.trim()?' · '+esc($('phone').value.trim()):'')+'</p>'+
      ($('address').value.trim()?'<p>Địa chỉ: '+esc($('address').value.trim())+'</p>':'')+
      (list.length?'<p>Serial: '+esc(spans(list).join(', '))+' ('+list.length+' serial)</p>':'')+
      '<p><b>Thành tiền '+money(quantity*+$('price').value)+'</b></p>','Ghi nhận bán hàng');
    if(!accepted)return;
    const result=await api('sales',{product_id:+$('product').value,quantity,
      unit_price:+$('price').value,customer:$('customer').value,phone:$('phone').value,address:$('address').value,
      serials:list});
    notify('Đã ghi nhận '+result.code+'. Oracle Scheduler sẽ đồng bộ công nợ.');await refresh();
  });
}

function debt(){
  return heading('Công nợ','Theo dõi giao dịch đã đồng bộ và số dư các kỳ đã chốt.')+
    panel('Công nợ theo giao dịch','<div class="fields">'+
      (financial()?field('Nhân viên','<select id="debt-staff"><option value="">Tất cả</option>'+accountOptions()+'</select>'):'')+
      field('Trạng thái','<select id="debt-status"><option value="">Tất cả</option>'+
        option('unpaid','Chưa thanh toán')+option('partial','Đã trả một phần')+option('paid','Đã thanh toán')+'</select>')+
      field('Mã giao dịch','<input id="debt-code" placeholder="Ví dụ BH_1_">')+
      '</div><div id="debt-list" style="margin-top:12px"></div>',
      financial()?'':link('request','Tạo yêu cầu'))+
    panel('Số dư đã chốt cuối ngày',table(['Ngày','Nhân viên','Đầu kỳ','Phát sinh','Đã trả','Điều chỉnh','Cuối kỳ','Hạn mức'],
      data.snapshots.map(s=>[esc(s.day),staffName(s.owner_id),...['opening_amount','debit_in_day','clear_in_day',
        'adjustment_amount','closing_amount','limit_amount'].map(k=>money(s[k]))])));
}

// Trạng thái công nợ: paid (còn nợ = 0), partial (đã trả một phần), unpaid (chưa trả).
const debtState = d => d.remain_amount===0?'paid':d.cleared_amount>0?'partial':'unpaid';

function drawDebts(){
  const staff=Number($('debt-staff')?.value||0);
  const status=$('debt-status').value;
  const code=$('debt-code').value.trim().toLocaleLowerCase('vi');
  const rows=data.debts.filter(d=>(!staff||d.owner_id===staff)&&(!status||debtState(d)===status)&&
    (!code||String(d.code).toLocaleLowerCase('vi').includes(code)));
  const labels={paid:badge('Đã thanh toán','ok'),partial:badge('Đã trả một phần','warn'),unpaid:badge('Chưa thanh toán','warn')};
  $('debt-list').innerHTML=table(['Mã bán','Nhân viên','Nợ gốc','Đã trả','Còn nợ','Trạng thái'],
    rows.map(d=>[esc(d.code),staffName(d.owner_id),money(d.debit_amount),money(d.cleared_amount),
      money(d.remain_amount),labels[debtState(d)]]))+
    '<p class="note">Hiển thị '+rows.length+' / '+data.debts.length+' giao dịch.</p>';
}

function request(){
  const eligible=data.debts.filter(d=>d.eligible);
  return heading('Yêu cầu thanh toán','Chọn các giao dịch bạn đã nộp đủ tiền và đính kèm chứng từ chuyển khoản.')+
    panel('Tạo yêu cầu mới',eligible.length?'<form id="request-form">'+
      table(['Chọn','Mã bán','Số tiền cần nộp'],eligible.map(d=>[
        '<input type="checkbox" name="debt" value="'+d.debt_id+'" aria-label="Chọn '+esc(d.code)+'">',
        esc(d.code),money(d.remain_amount)]))+'<div class="fields">'+
      field('Mã giao dịch ngân hàng','<input id="bank" maxlength="100" required>')+
      field('Chứng từ PDF, PNG hoặc JPEG · tối đa 1 MB',
        '<input type="file" id="file" accept="application/pdf,image/png,image/jpeg" required>')+
      '</div><div class="actions"><button class="primary">Gửi yêu cầu</button><b id="request-total">Tổng nộp '+money(0)+'</b></div></form>':
      '<p class="empty">Không có giao dịch đủ điều kiện thanh toán.</p>')+
    panel('Lịch sử yêu cầu',requestTable(data.requests));
}

function bindRequest(){
  const form=$('request-form');
  const selected=()=>new FormData(form).getAll('debt').map(Number);
  form.onchange=()=>{
    const ids=selected();
    $('request-total').textContent='Tổng nộp '+money(sum(data.debts.filter(d=>ids.includes(d.debt_id)),d=>d.remain_amount));
  };
  submit('request-form',async ()=>{
    const ids=selected(),file=$('file').files[0],bank=$('bank').value;
    if(!ids.length)throw Error('Chọn ít nhất một giao dịch.');
    if(!file||file.size>1048576||!file.size)throw Error('Chứng từ phải có dung lượng tối đa 1 MB.');
    const chosen=data.debts.filter(d=>ids.includes(d.debt_id));
    const accepted=await confirmDialog('Xác nhận gửi yêu cầu thanh toán',
      table(['Mã bán','Số tiền'],chosen.map(d=>[esc(d.code),money(d.remain_amount)]))+
      '<p>Mã chuyển khoản: <b>'+esc(bank)+'</b></p>'+
      '<p>Chứng từ: <b>'+esc(file.name)+'</b></p>'+
      '<p><b>Tổng nộp '+money(sum(chosen,d=>d.remain_amount))+'</b></p>','Gửi yêu cầu');
    if(!accepted)return;
    const raw=await new Promise((resolve,reject)=>{
      const reader=new FileReader();
      reader.onload=()=>resolve(reader.result.split(',')[1]);
      reader.onerror=()=>reject(Error('Không đọc được chứng từ.'));
      reader.readAsDataURL(file);
    });
    const result=await api('requests',{debt_ids:ids,bank_reference:bank,file_name:file.name,file_data:raw});
    notify('Đã gửi yêu cầu '+result.code);await refresh();
  });
}

function review(){
  return heading('Duyệt thanh toán','Mở hồ sơ, xem chứng từ và đối chiếu số tiền ngân hàng thực nhận.')+
    panel('Hồ sơ thanh toán',field('Trạng thái','<select id="review-filter"><option value="">Tất cả</option>'+
      option('pending','Chờ duyệt')+option('approved','Đã duyệt · Chờ xử lý')+option('paid','Đã thanh toán')+
      option('rejected','Từ chối')+'</select>')+'<div id="review-list" style="margin-top:12px">'+requestTable(data.requests)+'</div>');
}

function audit(){
  return heading('Lịch sử và tác vụ','Dữ liệu lịch sử và trạng thái tác vụ lấy trực tiếp từ Oracle.')+
    (financial()?panel('Oracle Scheduler',table(['Tác vụ','Bật','Trạng thái','Lần chạy cuối','Lần chạy tiếp','Số lần lỗi'],
      data.jobs.map(j=>[esc(j.job_name),esc(j.enabled),esc(j.state),displayTime(j.last_run),displayTime(j.next_run),j.failure_count]))):'')+
    '<div id="audit-log"><p class="empty">Đang tải lịch sử…</p></div>'+
    (financial()?panel('Hạn mức công nợ','<form id="limit-form"><div class="fields">'+field('Nhân viên',
      '<select id="limit-owner" required><option value="">Chọn nhân viên</option>'+accountOptions()+'</select>')+
      field('Hạn mức (₫)','<input type="number" id="limit" min="0" max="1000000000000000" required>')+
      '</div><button>Lưu hạn mức</button></form>'):'');
}

async function bindAudit(){
  if(financial()){
    $('limit-owner').onchange=()=>{
      $('limit').value=data.staff.find(s=>s.staff_id===+$('limit-owner').value)?.limit_amount??'';
    };
    submit('limit-form',async ()=>{
      await api('limits',{owner_id:+$('limit-owner').value,limit_amount:+$('limit').value});
      notify('Đã cập nhật hạn mức.');await refresh();
    });
  }
  const node=$('audit-log');
  try{
    const log=await api('history');
    node.innerHTML=panel('Lịch sử khóa/mở bán',table(['Nhân viên','Thao tác','Thời điểm','Người thay đổi'],
      log.locks.map(s=>[staffName(s.owner_id),esc(s.action_type),displayTime(s.changed_at),esc(s.changed_by)])))+
      panel('Biến động tồn kho','<div class="fields">'+
        (financial()?field('Kho','<select id="log-owner"><option value="">Tất cả</option>'+accountOptions()+'</select>'):'')+
        field('Mặt hàng','<select id="log-product"><option value="">Tất cả</option>'+
          data.products.map(p=>option(p.product_id,p.product_code+' · '+p.product_name)).join('')+'</select>')+
        '</div><div id="stock-log" style="margin-top:12px"></div>');
    const drawLog=()=>{
      const owner=Number($('log-owner')?.value||0),product=Number($('log-product').value||0);
      const rows=log.stock.filter(s=>(!owner||s.owner_id===owner)&&(!product||s.product_id===product));
      $('stock-log').innerHTML=table(['Kho','Mặt hàng','Tồn trước','Tồn sau','Thao tác','Thời điểm'],
        rows.map(s=>[staffName(s.owner_id),itemName(s.product_id),s.old_quantity,s.new_quantity,
          esc(s.action_type),displayTime(s.changed_at)]))+
        '<p class="note">Hiển thị '+rows.length+' / '+log.stock.length+' dòng (tối đa 200 dòng gần nhất).</p>';
    };
    drawLog();
    ['log-owner','log-product'].forEach(id=>{if($(id))$(id).onchange=drawLog;});
  }catch(error){node.innerHTML='<p class="note">'+esc(error.message)+'</p>';}
}

// Hộp thoại xác nhận: trả về true nếu bấm xác nhận, false nếu hủy hoặc đóng (Esc).
function confirmDialog(title,body,okLabel='Xác nhận'){
  return new Promise(resolve=>{
    const dlg=$('modal');
    let ok=false;
    dlg.innerHTML='<div class="row"><h2>'+title+'</h2></div>'+body+
      '<div class="actions" style="margin-top:16px"><button type="button" class="primary" id="confirm-ok">'+okLabel+
      '</button><button type="button" id="confirm-cancel">Hủy</button></div>';
    $('confirm-ok').onclick=()=>{ok=true;dlg.close();};
    $('confirm-cancel').onclick=()=>dlg.close();
    dlg.addEventListener('close',()=>resolve(ok),{once:true});
    if(!dlg.open)dlg.showModal();
  });
}

function modal(title, entries){
  const dlg=$('modal');
  dlg.innerHTML='<div class="row"><h2>'+title+'</h2><form method="dialog"><button aria-label="Đóng">×</button></form></div>'+entries;
  if(!dlg.open)dlg.showModal();
}

async function showRequest(id){
  const viewer=accountId;
  const r=await api('requests/'+id);
  if(viewer!==accountId)return;
  modal('Yêu cầu '+esc(r.code),'<p>'+staffName(r.owner_id)+' · '+requestStatus(r)+'</p>'+
    '<p>Mã chuyển khoản: <b>'+esc(r.bank_reference||'—')+'</b></p>'+
    '<p>Chứng từ: '+(r.has_file?button('download','Tải '+esc(r.proof_file_name)):
      esc(r.proof_file_name||'—')+(r.proof_file_name?' (chỉ có tên tệp)':''))+'</p>'+
    table(['Mã bán','Số tiền'],r.debts.map(d=>[esc(d.code),money(d.clear_amount)]))+
    '<p><b>Tổng nộp '+money(r.transfer_amount)+'</b></p>'+
    (r.received_amount!=null?'<p>Tiền thực nhận '+money(r.received_amount)+'</p>':'')+
    (r.reject_reason?'<p>Lý do: '+esc(r.reject_reason)+'</p>':'')+
    (r.processed_at?'<p>Đã xử lý: '+displayTime(r.processed_at)+'</p>':'')+
    (financial()&&r.status===1?'<form id="decision"><div class="fields">'+
      '<p class="full" style="margin:0">Phê duyệt sẽ ghi nhận tiền thực nhận bằng số tiền yêu cầu: <b>'+money(r.transfer_amount)+'</b>.</p>'+
      '<label class="full">Lý do từ chối (bắt buộc khi từ chối)<input id="reason" maxlength="500"></label>'+
      '</div><div class="actions"><button class="primary" value="approve">Phê duyệt</button>'+
      '<button value="reject">Từ chối</button></div></form>':''));
  if(r.has_file)$('download').onclick=task(async ()=>{
    const url=URL.createObjectURL(await api('requests/'+id+'/proof'));
    const a=document.createElement('a');a.href=url;a.download=r.proof_file_name||'chung-tu';a.click();
    setTimeout(()=>URL.revokeObjectURL(url),1000);
  });
  if($('decision'))submit('decision',async event=>{
    const decision=event.submitter.value;
    const reason=$('reason').value.trim();
    if(decision==='reject'&&!reason)throw Error('Vui lòng nhập lý do từ chối.');
    const approve=decision==='approve';
    const accepted=await confirmDialog(approve?'Xác nhận phê duyệt':'Xác nhận từ chối',
      '<p>Hồ sơ: <b>'+esc(r.code)+'</b> · '+staffName(r.owner_id)+'</p>'+
      '<p>Số tiền yêu cầu: <b>'+money(r.transfer_amount)+'</b></p>'+
      (approve?'<p>Ghi nhận tiền thực nhận bằng số tiền yêu cầu và giảm công nợ các giao dịch trong hồ sơ.</p>'
        :'<p>Lý do từ chối: '+esc(reason)+'</p>'),approve?'Phê duyệt':'Từ chối');
    if(!accepted){await showRequest(id);return;}
    await api('decisions',{request_id:id,decision,reason});
    $('modal').close();
    notify(decision==='approve'?'Đã duyệt. Oracle Scheduler sẽ xử lý giảm nợ.':'Đã từ chối hồ sơ.');
    await refresh();
  });
}

async function showReceipt(id){
  const viewer=accountId;
  const r=await api('receipts/'+id);
  if(viewer!==accountId)return;
  modal('Phiếu nhập '+esc(r.code),'<p>'+staffName(r.owner_id)+' · '+displayTime(r.trans_date)+'</p><p>'+
    esc(r.note)+'</p>'+table(['Mặt hàng','Số lượng','Đơn giá','Serial'],
      r.lines.map(l=>[itemName(l.product_id),l.quantity,money(l.unit_price),
        '<div class="serial-list">'+(l.serials.map(s=>esc(s.from_serial===s.to_serial?s.from_serial:
          s.from_serial+' – '+s.to_serial)).join(', ')||'—')+'</div>'])));
}

function render(){
  const visible=financial()?['home','receive','stock','debt','review','audit']:['home','stock','sale','debt','request','audit'];
  if(!visible.includes(page))page='home';
  $('crumb').textContent='Quản lý nội bộ / '+pages[page][1];
  $('nav').innerHTML=visible.map(p=>'<button data-page="'+p+'" '+(p===page?'class="active" aria-current="page"':'')+
    '><i aria-hidden="true">'+pages[p][0]+'</i>'+pages[p][1]+'</button>').join('');
  const views={home:dashboard,receive:receipt,stock,sale,debt,request,review,audit};
  $('main').innerHTML=views[page]();
  if(page==='receive')bindReceipt();
  if(page==='sale'&&$('sale-form'))bindSale();
  if(page==='request'&&$('request-form'))bindRequest();
  if(page==='audit')bindAudit();
  if(page==='debt'){
    drawDebts();
    ['debt-staff','debt-status'].forEach(id=>{if($(id))$(id).onchange=drawDebts;});
    $('debt-code').oninput=drawDebts;
  }
  if(page==='stock'){
    drawStock();$('stock-query').oninput=drawStock;
    if($('stock-owner'))$('stock-owner').onchange=drawStock;
  }
  if(page==='review')$('review-filter').onchange=event=>{
    const filter=event.target.value;
    const matches={pending:r=>r.status===1,approved:r=>r.status===2&&!r.processed_at,
      paid:r=>Boolean(r.processed_at),rejected:r=>r.status===3};
    $('review-list').innerHTML=requestTable(filter?data.requests.filter(matches[filter]):data.requests);
  };
}

document.addEventListener('click',async event=>{
  const b=event.target.closest('button');
  if(!b||$('role').disabled)return;
  const {page:p,remove,request,serial,receipt}=b.dataset;
  try{
    if(p){page=p;draft=[];await refresh();window.scrollTo(0,0);}
    if(b.id==='refresh'){if(data)await refresh();else await start();}
    if(remove!==undefined){draft.splice(+remove,1);drawDraft();}
    if(request)await showRequest(+request);
    if(receipt)await showReceipt(+receipt);
    if(serial){
      const [owner,product]=serial.split('/');
      await showSerials(owner,product);
    }
    if(b.dataset.copy!==undefined){
      await copyText(copyStore[+b.dataset.copy]);
      const old=b.textContent;b.textContent='Đã sao chép ✓';
      setTimeout(()=>{if(b.isConnected)b.textContent=old;},1500);
    }
  }catch(error){notify(error.message);}
});

$('role').onchange=task(async event=>{
  accountId=+event.target.value;sessionStorage.setItem('oracle-sale-account',String(accountId));
  draft=[];page='home';$('nav').innerHTML='';$('main').innerHTML='<p>Đang tải dữ liệu…</p>';
  await refresh();
});

async function start(){
  $('main').textContent='Đang kết nối Oracle…';
  try{
    accounts=await api('accounts');
    if(!accounts.length)throw Error('Schema chưa có tài khoản đang hoạt động.');
    accountId=Number(sessionStorage.getItem('oracle-sale-account'));
    if(!accounts.some(a=>a.staff_id===accountId))accountId=accounts[0].staff_id;
    $('role').innerHTML=accounts.map(a=>option(a.staff_id,(a.role_id===2?'Tài chính':'Nhân viên')+
      ' · '+a.staff_code+' · '+a.full_name)).join('');
    $('role').value=accountId;
    await refresh();
  }catch(error){
    $('main').innerHTML='<p class="note">'+esc(error.message)+'</p>'+button('retry','Thử lại');
    $('retry').onclick=start;
  }
}

start();
