import test from 'node:test';
import assert from 'node:assert/strict';
import {cropRect,inputFormat,compressPortrait,MAX_INPUT_BYTES} from '../src/web/portrait.js';

test('crop stays inside source and preserves 3:4 across portrait, landscape and zoom',()=>{
  for(const [w,h] of [[300,400],[400,300],[150,200],[17,900],[2000,1]])
    for(const z of [1,2,4])for(const x of [0,.5,1])for(const y of [0,.5,1]){
      const rect=cropRect(w,h,z,x,y);
      assert.ok(Math.abs(rect.width/rect.height-.75)<1e-9);
      assert.ok(rect.x>=0&&rect.y>=0&&rect.x+rect.width<=w+1e-9&&rect.y+rect.height<=h+1e-9);
    }
});
test('accepts JPEG and PNG magic only and enforces input boundary',()=>{
  assert.equal(inputFormat([255,216,255],MAX_INPUT_BYTES),'image/jpeg');
  assert.equal(inputFormat([137,80,78,71,13,10,26,10],10),'image/png');
  assert.throws(()=>inputFormat([255,216,255],MAX_INPUT_BYTES+1),e=>e.code==='PHOTO_INPUT_TOO_LARGE');
  assert.throws(()=>inputFormat([...new TextEncoder().encode('fake.jpg')],20),e=>e.code==='PHOTO_INVALID');
});
test('JPEG quality decreases and accepts the exact 8192-byte limit',async()=>{
  const qualities=[];
  const result=await compressPortrait({toBlob(callback,type,quality){assert.equal(type,'image/jpeg');qualities.push(quality);callback({size:quality>.6?9000:8192});}});
  assert.equal(result.size,8192);assert.equal(qualities[0],.9);assert.equal(qualities.at(-1),.6);
});
test('does not compress below agreed quality floor and rejects unreadable output',async()=>{
  let min=1;
  await assert.rejects(compressPortrait({toBlob(callback,type,q){min=Math.min(min,q);callback({size:8193});}}),e=>e.code==='PHOTO_TOO_LARGE');
  assert.equal(min,.35);
  await assert.rejects(compressPortrait({toBlob(callback){callback(null);}}),e=>e.code==='PHOTO_INVALID');
});
