package com.bossleader.python
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path

@Composable fun LanguageMark(path:String){
    val ext=path.substringAfterLast('.').lowercase()
    if(ext in listOf("html","htm","css","js","mjs","py")){
        Canvas(Modifier.size(19.dp)){
            val w=size.width;val h=size.height
            if(ext=="py"){
                drawRoundRect(Color(0xFF3776AB),Offset(w*.08f,h*.06f),Size(w*.65f,h*.52f),androidx.compose.ui.geometry.CornerRadius(w*.15f))
                drawRoundRect(Color(0xFFFFD343),Offset(w*.27f,h*.42f),Size(w*.65f,h*.52f),androidx.compose.ui.geometry.CornerRadius(w*.15f))
                drawCircle(Color.White,w*.045f,Offset(w*.25f,h*.18f));drawCircle(Color.White,w*.045f,Offset(w*.75f,h*.82f))
            }else{
                val js=ext=="js"||ext=="mjs";val css=ext=="css"
                val c=if(js)Color(0xFFF7DF1E)else if(css)Color(0xFF1572B6)else Color(0xFFE34F26)
                if(js)drawRect(c,Offset(w*.05f,h*.05f),Size(w*.9f,h*.9f))else drawPath(Path().apply{moveTo(w*.08f,h*.05f);lineTo(w*.92f,h*.05f);lineTo(w*.82f,h*.84f);lineTo(w*.5f,h*.96f);lineTo(w*.18f,h*.84f);close()},c)
                val ink=if(js)Color.Black else Color.White
                val points=if(css)listOf(.28f to .28f,.72f to .28f,.68f to .5f,.43f to .5f,.67f to .5f,.64f to .73f,.32f to .68f)else if(js)listOf(.48f to .32f,.48f to .72f,.3f to .72f,.3f to .62f)else listOf(.72f to .28f,.28f to .28f,.32f to .49f,.68f to .49f,.64f to .72f,.35f to .68f)
                points.zipWithNext().forEach{(a,b)->drawLine(ink,Offset(a.first*w,a.second*h),Offset(b.first*w,b.second*h),w*.09f)}
                if(js){drawLine(ink,Offset(w*.62f,h*.34f),Offset(w*.85f,h*.34f),w*.08f);drawLine(ink,Offset(w*.62f,h*.34f),Offset(w*.62f,h*.53f),w*.08f);drawLine(ink,Offset(w*.62f,h*.53f),Offset(w*.85f,h*.53f),w*.08f);drawLine(ink,Offset(w*.85f,h*.53f),Offset(w*.85f,h*.73f),w*.08f);drawLine(ink,Offset(w*.85f,h*.73f),Offset(w*.62f,h*.73f),w*.08f)}
            }
        }
    }else Text("≡",color=Color(0xFF92959B),fontSize=14.sp,fontWeight=FontWeight.Medium)
}
data class Completion(val label:String,val template:String)
private val html5="""<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <meta http-equiv="X-UA-Compatible" content="ie=edge">
  <title>Document</title>
</head>
<body>
  ¦
</body>
</html>"""
private val catalog=mapOf(
"py" to listOf(Completion("print()","print(¦)"),Completion("pass","pass"),Completion("def","def ¦():\n    pass"),Completion("input()","input(¦)"),Completion("range()","range(¦)"),Completion("len()","len(¦)"),Completion("import","import ¦"),Completion("for","for ¦ in range():\n    pass"),Completion("if","if ¦:\n    pass"),Completion("class","class ¦:\n    pass")),
"html" to listOf(Completion("html5",html5),Completion("div","<div>¦</div>"),Completion("p","<p>¦</p>"),Completion("h1","<h1>¦</h1>"),Completion("script","<script>¦</script>"),Completion("link","<link rel=\"stylesheet\" href=\"¦\">"),Completion("button","<button>¦</button>")),
"css" to listOf(Completion("display","display: ¦;"),Completion("color","color: ¦;"),Completion("background","background: ¦;"),Completion("padding","padding: ¦;"),Completion("margin","margin: ¦;"),Completion("font-size","font-size: ¦;")),
"js" to listOf(Completion("log","console.log(¦)"),Completion("console.log()","console.log(¦)"),Completion("function","function ¦() {\n    \n}"),Completion("const","const ¦ = "),Completion("let","let ¦ = "),Completion("document","document.¦")))
private fun token(v:TextFieldValue):String= v.text.take(v.selection.start).takeLastWhile{it.isLetterOrDigit()||it=='_'||it=='-'}
fun completionList(path:String,v:TextFieldValue):List<Completion>{
    if(!v.selection.collapsed)return emptyList()
    val t=token(v);if(t.isBlank())return emptyList()
    val ext=when(val e=path.substringAfterLast('.').lowercase()){ "htm"->"html";"mjs"->"js";else->e }
    return catalog[ext].orEmpty().filter{it.label.startsWith(t,true)&&it.template!=t}.take(6)
}
fun applyCompletion(v:TextFieldValue,c:Completion):TextFieldValue{
    val start=v.selection.start-token(v).length
    val marker=c.template.indexOf('¦')
    val text=c.template.replace("¦","")
    return TextFieldValue(v.text.replaceRange(start,v.selection.end,text),TextRange(start+if(marker<0)text.length else marker))
}
