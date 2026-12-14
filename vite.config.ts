import {defineConfig} from 'vite'
import vue from '@vitejs/plugin-vue'
const localHost='127.0.0.1:'+(process.env.INTEGRITY_WEB_PORT??'4173')
const ownOrigin='http://'+localHost
const backend='http://127.0.0.1:'+(process.env.INTEGRITY_API_PORT??'4181')
const api='/admin-api/integrity'
export default defineConfig(({command})=>{
  const token=command==='serve'&&process.env.VITE_SMS_CANARY!=='true'&&process.env.INTEGRITY_STANDALONE_ENABLED!=='true'?process.env.INTEGRITY_LOCAL_WRITER:undefined
  if(token&&!/^[a-f0-9]{64}$/.test(token))throw Error('Invalid local development credential')
  return {
    plugins:[vue(),{
      name:'local-questionnaire-proxy-boundary',
      configureServer(server){
        if(!token)return
        server.middlewares.use((req,res,next)=>{
          if(!req.url?.startsWith(api+'/'))return next()
          if(req.headers.host!==localHost||
            (req.headers.origin!==undefined&&req.headers.origin!==ownOrigin)||
            (req.headers['sec-fetch-site']!==undefined&&req.headers['sec-fetch-site']!=='same-origin')){
            res.statusCode=403
            res.setHeader('Content-Type','application/json')
            res.end(JSON.stringify({code:403,msg:'本地代理仅接受同源请求',data:null}))
            return
          }
          next()
        })
      }
    }],
    build:{target:['chrome87','edge88','firefox91','safari15']},
    server:{
      cors:false,
      proxy:{
        '/public-api/integrity':backend,
        [api]:{
          target:backend,
          configure(proxy){
            if(token)proxy.on('proxyReq',request=>request.setHeader('Authorization','Bearer '+token))
          }
        }
      }
    }
  }
})
