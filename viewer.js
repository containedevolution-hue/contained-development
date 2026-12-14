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
let model, paths, positions, ends=[], serial=0;
function draw(){renderer.render(scene,camera);}
controls.addEventListener('change',draw);
function frame(z=0) {
 const distance=385*Math.max(1,1/camera.aspect);
 controls.target.set(0,0,z*.28);
 camera.position.set(distance*.50,-distance*.64,distance*.59+z*.39);
 controls.update();draw();
}
new ResizeObserver(()=>{let w=innerWidth,h=innerHeight;renderer.setSize(w,h);camera.aspect=w/h;camera.updateProjectionMatrix();frame(model?.geometry.boundingBox?.max.z || 0);}).observe(document.body);
function dispose(object){if(object){scene.remove(object);object.geometry.dispose();object.material.dispose();}}
window.showModel=async(id)=>{
 const request=++serial;dispose(model);dispose(paths);model=paths=null;draw();
 if(!id)return;
 try{
 const response=await fetch('/mesh/'+id);
 if(!response.ok)throw Error();
 const geometry=new STLLoader().parse(await response.arrayBuffer());
 if(request!==serial){geometry.dispose();return;}
 geometry.computeBoundingBox();
 model=new THREE.Mesh(geometry,new THREE.MeshStandardMaterial({color:0xf29349,roughness:.66,flatShading:true}));
 scene.add(model);frame(geometry.boundingBox.max.z);
 const thumb=document.createElement('canvas');thumb.width=128;thumb.height=96;
 thumb.getContext('2d').drawImage(renderer.domElement,0,0,128,96);
 CD.thumbnail(id,thumb.toDataURL('image/png').split(',')[1]);
 }catch{CD.viewerError('The model preview could not be displayed.');}
};
window.showLayers=async(id)=>{
 try{
 const r=await fetch('/layers/'+id);const raw=await r.arrayBuffer();
 const view=new DataView(raw), n=view.getInt32(0,true);
 ends=Array.from(new Int32Array(raw,4,n));
 positions=new Float32Array(raw,4+4*n);
 dispose(paths);
 const geometry=new THREE.BufferGeometry();geometry.setAttribute('position',new THREE.BufferAttribute(positions,3));
 paths=new THREE.LineSegments(geometry,new THREE.LineBasicMaterial({color:0xd66325}));scene.add(paths);
 if(model)model.visible=false;
 window.layer(n-1);CD.layerCount(id,n);
 }catch{CD.viewerError('The layer preview could not be displayed.');}
};
window.layer=(i)=>{if(paths){paths.geometry.setDrawRange(i?ends[i-1]:0,ends[i]-(i?ends[i-1]:0));draw();}};
frame();CD.ready();

