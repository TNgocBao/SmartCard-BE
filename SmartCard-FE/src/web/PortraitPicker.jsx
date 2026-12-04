import React,{useEffect,useRef,useState} from 'react';
import {compressPortrait,cropRect,inputFormat} from './portrait.js';

export default function PortraitPicker({value,onChange,disabled}){
  const [image,setImage]=useState(null),[zoom,setZoom]=useState(1),[x,setX]=useState(.5),[y,setY]=useState(.5),[error,setError]=useState('');
  const canvas=useRef(null),sequence=useRef(0),current=useRef(null),notify=useRef(onChange);notify.current=onChange;
  useEffect(()=>()=>{sequence.current++;current.current?.close?.();},[]);
  useEffect(()=>{
    if(!image)return;
    const ticket=++sequence.current;setError('');notify.current({pending:true});
    const ctx=canvas.current.getContext('2d'),rect=cropRect(image.width,image.height,zoom,x,y);
    ctx.fillStyle='#fff';ctx.fillRect(0,0,150,200);ctx.drawImage(image,rect.x,rect.y,rect.width,rect.height,0,0,150,200);
    compressPortrait(canvas.current).then(async blob=>{
      const bytes=new Uint8Array(await blob.arrayBuffer());
      if(ticket!==sequence.current)return;
      const photoBase64=btoa(String.fromCharCode(...bytes));notify.current({photoBase64,bytes:blob.size,pending:false});
    }).catch(e=>{if(ticket===sequence.current){setError(e.code==='PHOTO_TOO_LARGE'?'Ảnh sau nén vượt quá 8 KiB. Hãy chọn ảnh khác.':'Không đọc được ảnh');notify.current({invalid:true});}});
  },[image,zoom,x,y]);
  async function choose(file){
    const ticket=++sequence.current;setError('');notify.current({pending:true});
    try{
      if(!file){notify.current(undefined);return;}
      const format=inputFormat(new Uint8Array(await file.slice(0,12).arrayBuffer()),file.size);
      // Decode actual content, not filename or the browser-supplied MIME.
      const bitmap=await createImageBitmap(new Blob([file],{type:format}),{imageOrientation:'from-image'});
      if(ticket!==sequence.current){bitmap.close();return;}
      if(bitmap.width*bitmap.height>40000000){bitmap.close();throw {code:'PHOTO_INVALID'};}
      current.current?.close?.();current.current=bitmap;setImage(bitmap);setZoom(1);setX(.5);setY(.5);
    }catch(e){if(ticket===sequence.current){setError(e.code==='PHOTO_INPUT_TOO_LARGE'?'Ảnh vượt quá 5 MB':'Không đọc được ảnh');notify.current({invalid:true});}}
  }
  function clear(){sequence.current++;current.current?.close?.();current.current=null;setImage(null);setError('');onChange(undefined);}
  return <div className="portrait-picker"><span className="portrait-title">Ảnh chân dung <small>(tùy chọn)</small></span>
    <input type="file" accept="image/jpeg,image/png,.jpg,.jpeg,.png" disabled={disabled} aria-label="Chọn ảnh chân dung" onChange={e=>{choose(e.target.files?.[0]);e.target.value='';}}/>
    <p className="muted">JPG hoặc PNG tối đa 5 MB. Cắt 3:4, lưu JPEG 150 × 200 px, tối đa 8 KiB. Không chọn ảnh mới sẽ giữ ảnh hiện tại trên thẻ.</p>
    {image&&<div className="portrait-crop"><canvas ref={canvas} width="150" height="200" aria-label="Xem trước vùng cắt ảnh chân dung"/>
      <div>{[['Phóng to',zoom,setZoom,1,4],['Vị trí ngang',x,setX,0,1],['Vị trí dọc',y,setY,0,1]].map(([label,v,set,min,max])=><label key={label}>{label}<input aria-label={label} disabled={disabled} type="range" min={min} max={max} step="0.01" value={v} onChange={e=>set(Number(e.target.value))}/></label>)}
        <p aria-live="polite">{value?.pending?'Đang xử lý ảnh…':value?.bytes?`Ảnh sau xử lý: ${value.bytes.toLocaleString('vi-VN')} byte / 8.192 byte`:''}</p>
        <button type="button" className="btn" disabled={disabled} onClick={clear}>Bỏ chọn ảnh mới</button>
      </div></div>}
    {!image&&(value?.invalid||value?.pending)&&<button type="button" className="btn" disabled={disabled} onClick={clear}>Bỏ chọn ảnh mới</button>}
    {error&&<p className="inline-error" role="alert">{error}</p>}
  </div>;
}
