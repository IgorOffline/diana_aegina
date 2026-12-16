grammar DianaAegina;

file      : function* EOF ;
function  : header DI statement* DO end=ID ;
header    : name=ID                   # plainHeader
          | GFX_MAIN AS title=ID      # gfxHeader
          ;

statement : call | valDecl ;
valDecl   : VAL ID TO expr ;

call : CALL name=ID ( WITH args )? ( WITH DI statement* DO end=ID )? ;
args : arg ( COMMA arg )* ;
arg  : name=ID COLON value=expr ;

expr : expr AS type=ID  # castExpr
     | STR  # strExpr
     | INT  # intExpr
     | ID   # idExpr
     ;

CALL        : 'call' ;
DI          : 'di' ;
DO          : 'do' ;
VAL         : 'val' ;
TO          : 'to' ;
GFX_MAIN    : 'gfx_main' ;
AS          : 'as' ;
WITH        : 'with' ;
COLON       : ':' ;
COMMA       : ',' ;

STR : '"' [a-z0-9_]* '"_str' ;  // e.g. "lorem_ipsum"_str
INT : [0-9]+ ( '_' [0-9]+ )* '_' [iu] ( '8' | '16' | '32' | '64' | '128' | 'size' ) ;
ID  : [a-z_] [a-z0-9_]* ;
WS  : [ \t\r\n]+ -> skip ;
