'use strict';
function fitPresentationBounds(b,area,min){
 const width=Math.min(area.width,Math.max(min.minWidth,b.width)),height=Math.min(area.height,Math.max(min.minHeight,b.height));
 return {x:Math.round(Math.max(area.x,Math.min(area.x+area.width-width,b.x))),y:Math.round(Math.max(area.y,Math.min(area.y+area.height-height,b.y))),width:Math.round(width),height:Math.round(height)};
}
module.exports={fitPresentationBounds};
