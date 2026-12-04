export const MAX_INPUT_BYTES=5*1024*1024, MAX_PORTRAIT_BYTES=8192;
export function cropRect(width,height,zoom=1,x=.5,y=.5){
  if(width<=0||height<=0||zoom<1||zoom>4||x<0||x>1||y<0||y>1)throw {code:'PHOTO_INVALID'};
  const w=Math.min(width,height*.75)/zoom,h=w/.75;
  return {x:(width-w)*x,y:(height-h)*y,width:w,height:h};
}
export function inputFormat(bytes,size){
  if(size>MAX_INPUT_BYTES)throw {code:'PHOTO_INPUT_TOO_LARGE'};
  const jpeg=bytes[0]===255&&bytes[1]===216&&bytes[2]===255;
  const png=[137,80,78,71,13,10,26,10].every((v,i)=>bytes[i]===v);
  if(!jpeg&&!png)throw {code:'PHOTO_INVALID'};
  return jpeg?'image/jpeg':'image/png';
}
export async function compressPortrait(canvas){
  for(let quality=90;quality>=35;quality-=5){
    const blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/jpeg',quality/100));
    if(!blob)throw {code:'PHOTO_INVALID'};
    if(blob.size<=MAX_PORTRAIT_BYTES)return blob;
  }
  throw {code:'PHOTO_TOO_LARGE'};
}
