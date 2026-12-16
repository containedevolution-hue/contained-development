import * as THREE from 'three';
import {OrbitControls} from 'three/addons/controls/OrbitControls.js';
import {STLLoader} from 'three/addons/loaders/STLLoader.js';

const scene = new THREE.Scene();
scene.background = new THREE.Color(0xeeeae1);
scene.up.set(0,0,1);
const camera = new THREE.PerspectiveCamera(38,1,1,2000);
camera.up.set(0,0,1);
const renderer = new THREE.WebGLRenderer({antialias:true,preserveDrawingBuffer:true});
renderer.setPixelRatio(Math.min(devicePixelRatio,2));
document.body.append(renderer.domElement);
const controls = new OrbitControls(camera,renderer.domElement);
controls.maxPolarAngle = Math.PI*.49;
controls.minDistance=40;
controls.maxDistance=850;
controls.enablePan=false;
scene.add(new THREE.HemisphereLight(0xfffcf3,0xa59f91,2.4));
const light = new THREE.DirectionalLight(0xfff7df,2.3);
light.position.set(-120,-80,260);
scene.add(light);
const board = new THREE.Mesh(new THREE.BoxGeometry(220,220,3),new THREE.MeshStandardMaterial({color:0x4e5149,roughness:.8}));
board.position.z=-1.55;
scene.add(board);
const grid = new THREE.GridHelper(220,22,0xc3a98e,0x797e72);
grid.rotation.x=Math.PI/2;
grid.position.z=-.01;
scene.add(grid);
let model, paths, activeId='', ends=[], serial=0;
let faceMode=false;
window.pickFace=on=>{
 faceMode=on;board.visible=grid.visible=!on;
 controls.maxPolarAngle=on?Math.PI:Math.PI*.49;controls.update();draw();
};
let tap=null, selected=false;
const hitTest=new THREE.Raycaster();
function selectModel(on){
 selected=on;
 if(model)model.material.color.setHex(on?0x168f88:0xf29349);

 if(activeId)CD.selection(activeId,on);
 draw();
}
renderer.domElement.addEventListener('pointerdown',event=>{
 if(!event.isPrimary){tap=null;return;}
 tap={id:event.pointerId,x:event.clientX,y:event.clientY};
});
renderer.domElement.addEventListener('pointermove',event=>{
 if(tap&&Math.hypot(event.clientX-tap.x,event.clientY-tap.y)>7)tap=null;
});
renderer.domElement.addEventListener('pointercancel',()=>{tap=null;});
renderer.domElement.addEventListener('pointerup',event=>{
 if(!tap||tap.id!==event.pointerId||!model)return;
 tap=null;
 const rect=renderer.domElement.getBoundingClientRect();
 const pointer=new THREE.Vector2((event.clientX-rect.left)/rect.width*2-1,1-(event.clientY-rect.top)/rect.height*2);
 hitTest.setFromCamera(pointer,camera);
 const hit=hitTest.intersectObject(model,false)[0];
 if(faceMode&&hit){
   const n=hit.face.normal, limit=n.dot(hit.point)+0.05, pos=model.geometry.attributes.position;
   for(let i=0;i<pos.count;i++)if(pos.getX(i)*n.x+pos.getY(i)*n.y+pos.getZ(i)*n.z>limit){
     CD.viewerError("Choose an outside face that can rest on the plate.");return;
   }
   window.pickFace(false);CD.flatFace(activeId,n.x,n.y,n.z);return;
 }
 if(!faceMode)selectModel(Boolean(hit));
});
window.selectCurrent=()=>{if(model)selectModel(true);};
function draw(){renderer.render(scene,camera);}
controls.addEventListener('change',draw);
function frame(z=0) {
 const distance=385*Math.max(1,1/camera.aspect);
 controls.target.set(0,0,z*.28);
 camera.position.set(distance*.50,-distance*.64,distance*.59+z*.39);
 controls.update();draw();
}
new ResizeObserver(()=>{let w=innerWidth,h=innerHeight;if(w<1||h<1)return;renderer.setSize(w,h);camera.aspect=w/h;camera.updateProjectionMatrix();if(model)draw();else frame();}).observe(document.body);
function dispose(object){if(object){scene.remove(object);object.geometry.dispose();object.material.dispose();}}
window.showModel=async(id,select=false)=>{
 window.pickFace(false);const request=++serial;activeId=id;selected=false;dispose(model);dispose(paths);model=paths=null;ends=[];draw();
 if(!id)return;
 try{
 const response=await fetch('/mesh/'+id);
 if(!response.ok)throw Error();
 const geometry=new STLLoader().parse(await response.arrayBuffer());
 if(request!==serial){geometry.dispose();return;}
 geometry.computeBoundingBox();
 model=new THREE.Mesh(geometry,new THREE.MeshStandardMaterial({color:0xf29349,roughness:.66,flatShading:true}));
 model.visible=!paths?.visible;scene.add(model);frame(geometry.boundingBox.max.z);
 const thumb=document.createElement('canvas');thumb.width=128;thumb.height=96;
 thumb.getContext('2d').drawImage(renderer.domElement,0,0,128,96);
 if(select)selectModel(true);
 CD.thumbnail(id,thumb.toDataURL('image/png').split(',')[1]);
 }catch{CD.viewerError('The model preview could not be displayed.');}
};
window.showLayers=async(id)=>{
 try{
 const request=serial;
 if(activeId!==id)return;
 const r=await fetch('/layers/'+id);const raw=await r.arrayBuffer();
 if(request!==serial||id!==activeId)return;
 const view=new DataView(raw), n=view.getInt32(0,true);
 ends=Array.from(new Int32Array(raw,4,n));
 const positions=new Float32Array(raw,4+4*n);
 dispose(paths);
 const geometry=new THREE.BufferGeometry();geometry.setAttribute('position',new THREE.InterleavedBufferAttribute(new THREE.InterleavedBuffer(positions,4),3,0));
 geometry.setAttribute('color',new THREE.InterleavedBufferAttribute(new THREE.InterleavedBuffer(new Uint8Array(raw,4+4*n),16),3,12,true));
 paths=new THREE.LineSegments(geometry,new THREE.LineBasicMaterial({vertexColors:true}));scene.add(paths);
 paths.visible=false;
 window.layer(n-1);CD.layerCount(id,n);
 }catch{CD.viewerError('The layer preview could not be displayed.');}
};
window.showLayerMode=(on)=>{
 if(!model||!paths)return;
 model.visible=!on;paths.visible=on;
 draw();
};
window.layer=(i)=>{if(paths&&i>=0&&i<ends.length){paths.geometry.setDrawRange(0,ends[i]);draw();}};
frame();CD.ready();
